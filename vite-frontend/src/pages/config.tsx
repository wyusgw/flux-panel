import { saveShortcut } from "@/utils/save-shortcut";
import { InlineError } from "@/components/error-notice";
import { tr } from "../i18n/index.ts";
import { inviteRegistrationPolicy } from "@/utils/invite-registration";
import { daysInMonth } from "@/utils/time";
import { resetDayOptions, ResetTimeSelect } from "@/components/reset-schedule-select";
import { DeleteOutlined, EditOutlined, FileAddOutlined } from "@/components/ant-icons";
import { SettingsDisclosure } from "@/components/settings-disclosure";
import { Collapse } from "@/components/collapse";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { StepNumberInput } from "@/components/step-number-input";
import { arrayMove } from '@dnd-kit/sortable';
import { useState, useEffect, useCallback, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button } from "@heroui/button";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Input, Textarea } from "@heroui/input";
import { Switch } from "@heroui/switch";
import { Select, SelectItem } from "@/components/select";
import { Modal, ModalBody, ModalContent, ModalFooter, ModalHeader, useDisclosure } from "@/components/draggable-modal";
import { Table, TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import toast from 'react-hot-toast';
import { showApiFailure } from '@/components/error-dialog';
import { updateConfigs } from '@/api';

import { isAdmin } from '@/utils/auth';
import { fetchSiteConfigs, clearConfigCache, saveSiteName } from '@/config/site';
import { HelpTooltip } from '@/components/help-tooltip';
import { FieldLabel, UnitField } from '@/components/form-field';
import { JsonEditor } from "@/components/json-editor";
import { EmptyState } from "@/components/empty-state";
import { ToastWarningIcon } from '@/components/toast-icons';

const TRANSPARENT_THEME_POLICIES = ['transparent_only', 'prefer_transparent', 'prefer_classic'];

type ConfigItem = {
  key: string;
  section: 'basic' | 'announcement' | 'advanced' | 'payment' | 'invitation';
  label: string;
  placeholder?: string;
  description?: string;
  options?: { label: string; value: string; description?: string }[];
  dependsOn?: string; // 依赖的配置项key
  dependsValues?: string[]; // 依赖的配置项值
  secret?: boolean; // 密钥类输入框：以密码形式显示
  defaultValue?: string; // 没配置过（或配置值无效）时按这个值处理；下拉框会据此显示默认选中项，依赖它的项也据此判断显示
} & (
  | { type: 'positiveInteger'; max: number }
  | { type: 'input' | 'switch' | 'select' | 'textarea' | 'time' | 'paymentChannels' | 'readonly' }
);

interface PaymentChannel {
  id: string;
  name: string;
  type: 'epay' | 'epusdt' | 'tokenpay' | 'cryptomus' | 'alipayf2f' | 'wechatnative';
  enabled: boolean;
  payTypes?: string[];
  config?: Record<string, string>;
}

const MAX_PAY_TYPE_LENGTH = 20;

function parsePaymentChannelDraft(text: string): PaymentChannel[] {
  const channels = JSON.parse(text);
  if (!Array.isArray(channels)) throw new Error(tr("支付渠道配置必须是 JSON 数组"));

  const ids = new Set<string>();
  for (const [index, channel] of channels.entries()) {
    if (!channel || typeof channel !== 'object' || Array.isArray(channel)
      || typeof channel.id !== 'string' || !channel.id.trim() || channel.id.length > 64
      || typeof channel.type !== 'string' || !channel.type.trim() || typeof channel.enabled !== 'boolean'
      || (channel.payTypes != null && (!Array.isArray(channel.payTypes) || channel.payTypes.some((type: unknown) => typeof type !== 'string')))
      || (channel.config != null && (typeof channel.config !== 'object' || Array.isArray(channel.config)
        || Object.values(channel.config).some(value => value != null && typeof value === 'object')))) {
      throw new Error(tr("第 {0} 个渠道的格式有误，请检查 id、type、enabled 和配置字段", index + 1));
    }
    if (ids.has(channel.id)) throw new Error(tr("第 {0} 个渠道的 ID 重复", index + 1));
    ids.add(channel.id);
    if (channel.enabled) {
      if (!Object.prototype.hasOwnProperty.call(CHANNEL_FIELDS, channel.type)) {
        throw new Error(tr("第 {0} 个渠道的支付类型不受支持", index + 1));
      }
      const missing = CHANNEL_FIELDS[channel.type].filter(field =>
        field.required && !String(channel.config?.[field.key] ?? '').trim());
      if (missing.length) throw new Error(tr("第 {0} 个渠道请填写{1}", index + 1, missing.map(field => field.label).join(tr("、"))));
    }
    if (channel.type === 'tokenpay' && Array.from(String(channel.config?.currency ?? '').trim()).length > MAX_PAY_TYPE_LENGTH) {
      throw new Error(tr("第 {0} 个渠道的 TokenPay 币种不能超过 {1} 个字符", index + 1, MAX_PAY_TYPE_LENGTH));
    }
    if (channel.type === 'epay') {
      const payTypes: string[] = channel.payTypes ?? [];
      if (payTypes.length > 1) {
        throw new Error(tr("第 {0} 个易支付渠道只能设置一种付款方式", index + 1));
      }
      if (payTypes.some(value => Array.from(value.trim()).length > MAX_PAY_TYPE_LENGTH)) {
        throw new Error(tr("第 {0} 个易支付渠道的付款方式值不能超过 {1} 个字符", index + 1, MAX_PAY_TYPE_LENGTH));
      }
    }
    if (typeof channel.name !== 'string' || !channel.name.trim() || Array.from(channel.name).length > 100) {
      throw new Error(tr("第 {0} 个渠道的名称须为 1 至 100 个字符", index + 1));
    }
  }
  return channels;
}

interface ChannelField {
  key: string;
  label: string;
  help?: string;
  placeholder?: string;
  password?: boolean;
  required?: boolean;
}

/** 各支付类型需要填写的字段，必填项与后端 RechargeServiceImpl.isConfigComplete 一致 */
const CHANNEL_FIELDS: Record<string, ChannelField[]> = {
  epay: [
    { key: 'url', label: 'URL', help: tr("易支付接口地址，例如 https://pay.example.com"), required: true },
    { key: 'pid', label: tr("PID / 商户号"), placeholder: tr("只有部分支付类型需要填写"), required: true },
    { key: 'secret', label: tr("Secret / 密钥"), password: true, required: true }
  ],
  epusdt: [
    { key: 'url', label: 'URL', help: tr("EPUSDT 服务地址，例如 https://epusdt.example.com"), required: true },
    { key: 'secret', label: tr("API 令牌"), help: tr("EPUSDT 配置文件中的 api_auth_token"), password: true, required: true }
  ],
  tokenpay: [
    { key: 'url', label: 'URL', help: tr("TokenPay 服务地址，例如 https://tokenpay.example.com"), required: true },
    { key: 'secret', label: tr("API 令牌"), help: tr("TokenPay 配置文件中的 ApiToken"), password: true, required: true },
    { key: 'currency', label: tr("币种"), help: tr("TokenPay 支持的币种代码，例如 USDT_TRC20、TRX、EVM_ETH_USDT_ERC20"), placeholder: 'USDT_TRC20', required: true }
  ],
  cryptomus: [
    { key: 'pid', label: tr("商户 UUID"), help: tr("Cryptomus 后台商户设置中的 Merchant ID"), required: true },
    { key: 'secret', label: tr("支付 API 密钥"), password: true, required: true },
    { key: 'currency', label: tr("账单币种"), help: tr("创建账单使用的币种，留空为 CNY；若 Cryptomus 不支持人民币，可填 USD 等并设置汇率"), placeholder: 'CNY' },
    { key: 'rate', label: tr("汇率"), help: tr("1 单位账单币种等于多少元人民币，例如 USD 填 7.2；账单币种为 CNY 时无需填写"), placeholder: '7.2' },
    { key: 'url', label: tr("API 地址"), help: tr("留空使用 https://api.cryptomus.com"), placeholder: 'https://api.cryptomus.com' }
  ],
  alipayf2f: [
    { key: 'pid', label: 'AppID', help: tr("支付宝开放平台中已签约「当面付」的应用 AppID"), required: true },
    { key: 'secret', label: tr("应用私钥"), help: tr("RSA2 应用私钥，需为 PKCS8 格式（支付宝密钥工具中的「PKCS8(Java适用)」）"), password: true, required: true },
    { key: 'publicKey', label: tr("支付宝公钥"), help: tr("开放平台「接口加签方式」中的支付宝公钥（不是应用公钥）"), password: true, required: true },
    { key: 'url', label: tr("网关地址"), help: tr("留空使用正式环境 https://openapi.alipay.com/gateway.do；沙箱填 https://openapi-sandbox.dl.alipaydev.com/gateway.do"), placeholder: 'https://openapi.alipay.com/gateway.do' }
  ],
  wechatnative: [
    { key: 'pid', label: tr("商户号 MchID"), help: tr("微信支付商户平台的商户号，需已开通 Native 支付"), required: true },
    { key: 'appId', label: 'AppID', help: tr("与商户号绑定的公众号、小程序或开放平台应用的 AppID"), required: true },
    { key: 'serialNo', label: tr("商户证书序列号"), help: tr("商户平台「API安全」中商户 API 证书的序列号"), required: true },
    { key: 'secret', label: tr("商户 API 私钥"), help: tr("商户 API 证书中 apiclient_key.pem 的全部内容"), password: true, required: true },
    { key: 'apiV3Key', label: tr("APIv3 密钥"), help: tr("商户平台「API安全」中设置的 32 位 APIv3 密钥，用于解密支付通知"), password: true, required: true },
    { key: 'publicKey', label: tr("微信支付公钥"), help: tr("商户平台「API安全」中的微信支付公钥（pub_key.pem）；使用平台证书的商户可填平台证书内容"), password: true, required: true },
    { key: 'url', label: tr("API 地址"), help: tr("留空使用 https://api.mch.weixin.qq.com"), placeholder: 'https://api.mch.weixin.qq.com' }
  ]
};

/** 易支付付款方式，与后端 RechargeServiceImpl.PAY_TYPE_LABELS 一致 */
const EPAY_PAY_TYPES = [
  { value: 'alipay', label: tr("支付宝") },
  { value: 'wxpay', label: tr("微信支付") },
  { value: 'qqpay', label: tr("QQ钱包") },
  { value: 'usdt', label: 'USDT' }
];
const CUSTOM_EPAY_PAY_TYPE = 'custom';

function singleEpayPayType(payTypes?: string[]) {
  if (!Array.isArray(payTypes)) return undefined;
  if (payTypes.length === 1) {
    return typeof payTypes[0] === 'string' ? payTypes[0].trim() || undefined : undefined;
  }
  return payTypes.find(value => EPAY_PAY_TYPES.some(type => type.value === value));
}

function EPayPaymentOptions({ selection, onChange, customValue, onCustomChange }: {
  selection?: string;
  onChange: (selection?: string) => void;
  customValue: string;
  onCustomChange: (value: string) => void;
}) {
  const [isOpen, setIsOpen] = useState(false);

  return (
    <SettingsDisclosure title={tr("付款方式")} help={tr("选择支付服务商已开通的方式")} isOpen={isOpen} onOpenChange={setIsOpen}>
      <Select aria-label={tr("选择付款方式")} size="sm" variant="bordered"
        placeholder={tr("留空則為默認")}
        selectionMode="single"
        isClearable
        popoverProps={{ placement: 'top' }}
        selectedKeys={selection ? [selection] : []}
        onSelectionChange={(keys) => {
          if (keys !== 'all') {
            onChange(keys.values().next().value as string | undefined);
          }
        }}>
        {[...EPAY_PAY_TYPES, { value: CUSTOM_EPAY_PAY_TYPE, label: tr("自定義") }]
          .map(type => <SelectItem key={type.value}>{type.label}</SelectItem>)}
      </Select>
      {selection === CUSTOM_EPAY_PAY_TYPE && (
        <Input label={<HelpTooltip content={tr("輸入易支付服務商提供的 type 值，最多 {0} 個字符", MAX_PAY_TYPE_LENGTH)}>{tr("付款方式值")}</HelpTooltip>}
          labelPlacement="outside-top" size="sm" variant="bordered"
          autoComplete="off" value={customValue} onValueChange={onCustomChange} />
      )}
    </SettingsDisclosure>
  );
}

const PAYMENT_TYPES: { label: string; value: PaymentChannel['type'] }[] = [
  { label: 'EPay', value: 'epay' },
  { label: 'EPUSDT', value: 'epusdt' },
  { label: 'TokenPay', value: 'tokenpay' },
  { label: 'Cryptomus', value: 'cryptomus' },
  { label: 'AlipayF2F', value: 'alipayf2f' },
  { label: 'WechatPayNative', value: 'wechatnative' }
];


const CONFIG_SECTIONS = [
  { key: 'basic', title: tr("基本"), description: tr("站点名称、注册权限与主题展示策略") },
  { key: 'announcement', title: tr("站点公告"), description: tr("显示在用户主页的公告内容") },
  { key: 'advanced', title: tr("高级设置"), description: tr("网络访问、流量重置与诊断参数") },
  { key: 'payment', title: tr("支付设置"), description: tr("支付功能开关与服务商配置") },
  { key: 'invitation', title: tr("邀请设置") }
] as const;

// 网站配置项定义
const CONFIG_ITEMS: ConfigItem[] = [
  {
    key: 'app_name',
    section: 'basic',
    label: tr("站点名称"),
    placeholder: tr("请输入站点名称"),
    description: tr("在浏览器标签页和导航栏显示的应用名称"),
    type: 'input'
  },
  {
    key: 'allow_register',
    section: 'basic',
    label: tr("允许注册"),
    description: tr("关闭后，站点将不再接受新用户自助注册"),
    type: 'switch'
  },
  {
    key: 'invite_register_policy',
    section: 'invitation',
    label: tr("邀请注册策略"),
    defaultValue: 'disabled',
    description: tr("设为仅邀请码时，注册页面必须填写有效的邀请码"),
    type: 'select',
    options: [
      { label: tr("无限制"), value: 'disabled' },
      { label: tr("可选填写"), value: 'optional' },
      { label: tr("仅邀请码注册"), value: 'required' }
    ]
  },
  {
    key: 'captcha_enabled',
    section: 'basic',
    label: tr("登录验证码"),
    description: tr("开启后，用户登录时需要完成验证码验证"),
    type: 'select',
    defaultValue: 'false',
    options: [{ label: tr("无"), value: 'false' }, { label: tr("启用"), value: 'true' }]
  },
  {
    key: 'captcha_provider',
    section: 'basic',
    label: tr("验证码类型"),
    description: tr("可使用自带验证码、Google reCAPTCHA、Cloudflare Turnstile 或 hCaptcha"),
    type: 'select',
    defaultValue: 'BUILT_IN',
    dependsOn: 'captcha_enabled',
    dependsValues: ['true'],
    options: [
      { label: tr("自带验证码"), value: 'BUILT_IN', description: tr("面板内置，不依赖第三方服务") },
      { label: 'Google reCAPTCHA', value: 'GOOGLE', description: tr("Google reCAPTCHA v2（我不是机器人），需要填写下方的站点密钥和服务端密钥") },
      { label: 'Cloudflare Turnstile', value: 'CLOUDFLARE', description: tr("Cloudflare Turnstile，需要填写下方的站点密钥和服务端密钥") },
      { label: 'hCaptcha', value: 'HCAPTCHA', description: tr("请填写下方的 hCaptcha 站点密钥和服务端密钥") }
    ]
  },
  {
    key: 'captcha_type',
    section: 'basic',
    label: tr("自带验证码类型"),
    description: tr("选择自带验证码的显示类型，不同类型有不同的安全级别"),
    type: 'select',
    dependsOn: 'captcha_provider',
    dependsValues: ['BUILT_IN'],
    options: [
      { label: tr("随机类型"), value: 'RANDOM', description: tr("系统随机选择验证码类型") },
      { label: tr("滑块验证码"), value: 'SLIDER', description: tr("拖动滑块完成拼图验证") },
      { label: tr("文字点选验证码"), value: 'WORD_IMAGE_CLICK', description: tr("按顺序点击指定文字") },
      { label: tr("旋转验证码"), value: 'ROTATE', description: tr("旋转图片到正确角度") },
      { label: tr("拼图验证码"), value: 'CONCAT', description: tr("拖动滑块完成图片拼接") }
    ]
  },
  {
    key: 'captcha_google_site_key',
    section: 'basic',
    label: tr("Google 站点密钥 (Site Key)"),
    placeholder: '6Lc...',
    description: tr("在 Google reCAPTCHA 管理后台创建 v2 复选框类型的密钥后获得，显示在登录页上。需要服务端也能访问 Google，两个密钥没填全时自动退回自带验证码"),
    type: 'input',
    dependsOn: 'captcha_provider',
    dependsValues: ['GOOGLE']
  },
  {
    key: 'captcha_google_secret_key',
    section: 'basic',
    label: tr("Google 服务端密钥 (Secret Key)"),
    description: tr("只保存在服务端用于校验，不会出现在页面上，也不会返回给普通用户"),
    type: 'input',
    secret: true,
    dependsOn: 'captcha_provider',
    dependsValues: ['GOOGLE']
  },
  {
    key: 'captcha_cloudflare_site_key',
    section: 'basic',
    label: tr("Cloudflare 站点密钥 (Site Key)"),
    placeholder: '0x4AAA...',
    description: tr("在 Cloudflare 控制台的 Turnstile 里添加站点后获得，显示在登录页上。两个密钥没填全时自动退回自带验证码"),
    type: 'input',
    dependsOn: 'captcha_provider',
    dependsValues: ['CLOUDFLARE']
  },
  {
    key: 'captcha_cloudflare_secret_key',
    section: 'basic',
    label: tr("Cloudflare 服务端密钥 (Secret Key)"),
    description: tr("只保存在服务端用于校验，不会出现在页面上，也不会返回给普通用户"),
    type: 'input',
    secret: true,
    dependsOn: 'captcha_provider',
    dependsValues: ['CLOUDFLARE']
  },
  {
    key: 'captcha_hcaptcha_site_key',
    section: 'basic',
    label: tr("hCaptcha 站点密钥 (Site Key)"),
    description: tr("在 hCaptcha 控制台添加站点后获取。任一密钥留空时，登录页会使用自带验证码"),
    type: 'input',
    dependsOn: 'captcha_provider',
    dependsValues: ['HCAPTCHA']
  },
  {
    key: 'captcha_hcaptcha_secret_key',
    section: 'basic',
    label: tr("hCaptcha 服务端密钥 (Secret Key)"),
    description: tr("只保存在服务端用于校验，不会出现在页面上，也不会返回给普通用户"),
    type: 'input',
    secret: true,
    dependsOn: 'captcha_provider',
    dependsValues: ['HCAPTCHA']
  },
  {
    key: 'user_device_group_enabled',
    section: 'basic',
    label: tr("允许用户自带出口（单端隧道）"),
    description: tr("开启后，普通用户可以自建设备组（入口或出口），把自己的设备接入面板用于转发规则"),
    type: 'switch'
  },
  {
    key: 'allow_looking_glass',
    section: 'basic',
    label: tr("允许 Looking Glass"),
    description: tr("允许用户使用节点网络诊断功能"),
    type: 'switch'
  },
  {
    key: 'allow_private_forward_target',
    section: 'advanced',
    label: tr("允许转发到内网地址"),
    description: tr("开启后普通用户可以把规则转发到内网地址，也可以诊断内网地址。回环和节点自身地址始终不允许，管理员和用户自己的节点不受限"),
    type: 'switch'
  },
  {
    key: 'looking_glass_hide_ip',
    dependsOn: 'allow_looking_glass',
    dependsValues: ['true'],
    section: 'basic',
    label: tr("诊断结果隐藏 IP"),
    description: tr("在 Looking Glass 结果中隐藏服务器与目标 IP 地址"),
    type: 'select',
    defaultValue: 'false',
    options: [{ label: tr("不隐藏"), value: 'false' }, { label: tr("隐藏"), value: 'true' }]
  },
  {
    key: 'theme_policy',
    section: 'basic',
    label: tr("主题策略"),
    defaultValue: 'classic_only',
    description: tr("决定用户端可以使用哪种主题：仅允许其中一种，或两种都允许、默认优先显示其中一种。使用透明主题需要先配置下方的背景图 URL"),
    type: 'select',
    options: [
      { label: tr("仅允许经典主题"), value: 'classic_only' },
      { label: tr("仅允许透明主题"), value: 'transparent_only' },
      { label: tr("优先显示经典主题"), value: 'prefer_classic' },
      { label: tr("优先显示透明主题"), value: 'prefer_transparent' }
    ]
  },
  {
    key: 'transparent_theme_landscape_url',
    section: 'basic',
    label: tr("透明主题背景图 URL （横屏视角）"),
    dependsOn: 'theme_policy',
    dependsValues: TRANSPARENT_THEME_POLICIES,
    type: 'input'
  },
  {
    key: 'transparent_theme_portrait_url',
    section: 'basic',
    label: tr("透明主题背景图 URL （竖屏视角）"),
    dependsOn: 'theme_policy',
    dependsValues: TRANSPARENT_THEME_POLICIES,
    type: 'input'
  },
  {
    key: 'node_traffic_reset_day',
    section: 'advanced',
    label: tr("节点流量重置日"),
    type: 'select',
    defaultValue: '1',
    options: resetDayOptions
  },
  {
    key: 'node_traffic_reset_time',
    section: 'advanced',
    label: tr("节点流量重置时间"),
    type: 'time'
  },
  {
    key: 'diagnosis_ping_count',
    section: 'advanced',
    label: tr("诊断连接次数"),
    placeholder: '5',
    description: tr("转发、隧道诊断时每段做几次 TCP 连接（结果卡片里显示的就是这一次的结果），范围 1-30，次数越多耗时越长，留空则按 5 次处理"),
    type: 'positiveInteger',
    max: 30
  },
  {
    key: 'site_announcement',
    section: 'announcement',
    label: tr("站点公告"),
    placeholder: tr("以 < 开头则显示为 HTML"),
    description: tr("显示在所有用户首页的公告内容，以 < 开头时按 HTML 显示（会过滤脚本和表单等不安全的内容），否则按纯文本原样换行显示，留空则不显示"),
    type: 'textarea'
  },
  { key: 'invite_recurring_commission', section: 'invitation', label: tr("循环返佣"), type: 'switch',
    description: tr("开启后每笔成功充值都可返佣；关闭后每位受邀用户仅计佣一次。") },
  { key: 'invite_require_telegram', section: 'invitation', label: tr("强制绑定 Telegram"), type: 'switch',
    description: tr("使用邀请码注册前，受邀者须在站点 Telegram 机器人私聊中领取验证码。") },
  { key: 'invite_commission_percent', section: 'invitation', label: tr("充值本金返佣比例（不含手续费）"), type: 'input' },
  {
    key: 'payment_min_amount',
    section: 'payment',
    label: tr("最小支付金额"),
    placeholder: tr("例如：10.00"),
    description: tr("订单金额低于该数值时不允许创建支付订单，单位为元"),
    type: 'input'
  },
  {
    key: 'payment_config_json',
    section: 'payment',
    label: tr("支付渠道配置"),
    description: tr("添加支付渠道后，配置渠道名称、类型与是否启用"),
    type: 'paymentChannels'
  },
];

export default function ConfigPage() {
  const navigate = useNavigate();
  const [configs, setConfigs] = useState<Record<string, string>>({});
  const [customNodeReset, setCustomNodeReset] = useState(false);
  const lastResetDay = daysInMonth();
  const showCustomNodeReset = customNodeReset || Number(configs.node_traffic_reset_day) > lastResetDay ||
    (configs.node_traffic_reset_time ?? '00:00') !== '00:00';
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const loadRequest = useRef(0);
  // 正在保存的分区：只让被点击的保存按钮转圈，其他分区的按钮在此期间仅禁用
  const [savingSection, setSavingSection] = useState<ConfigItem['section'] | null>(null);
  const [originalConfigs, setOriginalConfigs] = useState<Record<string, string>>({});
  const [paymentChannels, setPaymentChannels] = useState<PaymentChannel[]>([]);
  const [channelToDelete, setChannelToDelete] = useState<PaymentChannel | null>(null);
  const { isOpen: isChannelConfigOpen, onOpen: onChannelConfigOpen, onClose: onChannelConfigClose } = useDisclosure();
  const [configuringChannel, setConfiguringChannel] = useState<PaymentChannel | null>(null);
  const [epayPayTypeSelection, setEpayPayTypeSelection] = useState<string>();
  const { isOpen: isPaymentJsonOpen, onOpen: onPaymentJsonOpen, onClose: onPaymentJsonClose } = useDisclosure();
  const [paymentJsonDraft, setPaymentJsonDraft] = useState('');
  const [paymentJsonError, setPaymentJsonError] = useState('');

  const paymentEditVersion = useRef(0);
  useEffect(() => {
    paymentEditVersion.current++;
  }, [paymentJsonDraft, configuringChannel, epayPayTypeSelection, isPaymentJsonOpen, isChannelConfigOpen]);

  // 权限检查
  useEffect(() => {
    if (!isAdmin()) {
      toast.error(tr("权限不足，只有管理员可以访问此页面"));
      navigate('/dashboard', { replace: true });
      return;
    }
  }, [navigate]);

  const loadConfigs = useCallback(async () => {
    const request = ++loadRequest.current;
    setLoading(true);
    setLoadFailed(false);
    try {
      const configData = await fetchSiteConfigs();
      if (request !== loadRequest.current) return;

      try {
        const parsedChannels = JSON.parse(configData.payment_config_json || '[]');
        setPaymentChannels(Array.isArray(parsedChannels)
          ? parsedChannels.filter(channel => channel && typeof channel.id === 'string' && typeof channel.type === 'string'
            && (channel.name == null || typeof channel.name === 'string'))
          : []);
      } catch {
        setPaymentChannels([]);
      }

      const day = configData.node_traffic_reset_day?.trim() || '';
      const time = configData.node_traffic_reset_time?.trim() || '';
      const settings = {
        invite_recurring_commission: 'false',
        invite_require_telegram: 'false',
        invite_commission_percent: '0',
        ...configData,
        invite_register_policy: inviteRegistrationPolicy(configData.invite_register_policy, configData.invite_enabled),
        node_traffic_reset_day: /^[+-]?\d+$/.test(day) ? String(Math.max(1, Math.min(31, Number(day)))) : '1',
        node_traffic_reset_time: /^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d(\.\d{1,9})?)?$/.test(time) ? time.slice(0, 5) : '00:00',
      };
      setCustomNodeReset(false);
      setConfigs(settings);
      setOriginalConfigs(settings);
    } catch {
      if (request === loadRequest.current) setLoadFailed(true);
    } finally {
      if (request === loadRequest.current) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadConfigs();
    return () => { ++loadRequest.current; };
  }, [loadConfigs]);

  // 处理配置项变更
  const handleConfigChange = (key: string, value: string) => {
    let newConfigs = { ...configs, [key]: value };
    
    // 特殊处理：启用验证码时，如果验证码类型未设置，默认为随机
    if (key === 'captcha_enabled' && value === 'true') {
      if (!newConfigs.captcha_type) {
        newConfigs.captcha_type = 'RANDOM';
      }
    }
    
    setConfigs(newConfigs);
  };

  const normalizeChannels = (channels: PaymentChannel[]) => channels.map(channel => {
    if (channel.type !== 'epay' || channel.payTypes == null) return channel;
    const payType = singleEpayPayType(channel.payTypes);
    return { ...channel, payTypes: payType ? [payType] : [] };
  });

  const updatePaymentChannels = (channels: PaymentChannel[]) => {
    const updated = normalizeChannels(channels);
    setPaymentChannels(updated);
    handleConfigChange('payment_config_json', JSON.stringify(updated));
  };

  // 快捷键直接提交当前渠道快照，不依赖尚未更新的 React 状态，也不提交最低充值金额。
  const finishPaymentEdit = async (channels: PaymentChannel[] | null, close: () => void, persist: boolean) => {
    if (!persist) {
      if (channels) updatePaymentChannels(channels);
      close();
      return;
    }
    const version = paymentEditVersion.current;
    const updated = channels && normalizeChannels(channels);
    const json = updated ? JSON.stringify(updated) : configs.payment_config_json;
    const saved = await handleSave('payment', { payment_config_json: json });
    if (!saved) return;
    if (updated) {
      setPaymentChannels(updated);
      setConfigs(previous => ({ ...previous, payment_config_json: json }));
    }
    if (version === paymentEditVersion.current) close();
  };

  const movePaymentChannel = (fromId: string, toId: string) => {
    const from = paymentChannels.findIndex(channel => channel.id === fromId);
    const to = paymentChannels.findIndex(channel => channel.id === toId);
    if (from >= 0 && to >= 0) updatePaymentChannels(arrayMove(paymentChannels, from, to));
  };

  const confirmDeletePaymentChannel = () => {
    if (!channelToDelete) return;
    updatePaymentChannels(paymentChannels.filter(channel => channel.id !== channelToDelete.id));
    setChannelToDelete(null);
  };

  const openPaymentJson = () => {
    const raw = configs.payment_config_json?.trim() || '[]';
    try {
      setPaymentJsonDraft(JSON.stringify(JSON.parse(raw), null, 2));
    } catch {
      setPaymentJsonDraft(raw);
    }
    setPaymentJsonError('');
    onPaymentJsonOpen();
  };

  const applyPaymentJson = (persist = false) => {
    try {
      const channels = parsePaymentChannelDraft(paymentJsonDraft);
      let current: string | undefined;
      try {
        current = JSON.stringify(JSON.parse(configs.payment_config_json?.trim() || '[]'));
      } catch {
        // 编辑器也允许用空数组修复损坏的旧配置。
      }
      void finishPaymentEdit(JSON.stringify(channels) !== current ? channels : null, onPaymentJsonClose, persist);
    } catch (error) {
      const message = error instanceof SyntaxError ? tr("JSON 语法有误，请检查后重试") : (error as Error).message;
      setPaymentJsonError(message);
      toast.error(message);
    }
  };

  const addPaymentChannel = () => {
    setEpayPayTypeSelection(undefined);
    setConfiguringChannel({
      id: crypto.randomUUID?.() || `${Date.now()}-${Math.random()}`,
      name: '', type: 'epay', enabled: false, payTypes: [], config: {}
    });
    onChannelConfigOpen();
  };

  const openChannelConfig = (channel: PaymentChannel) => {
    const config = Object.fromEntries(Object.entries(channel.config ?? {}).map(([key, value]) => [key, String(value ?? '')]));
    const payType = singleEpayPayType(channel.payTypes);
    const usesCustomPayType = payType && !EPAY_PAY_TYPES.some(type => type.value === payType);
    setEpayPayTypeSelection(usesCustomPayType ? CUSTOM_EPAY_PAY_TYPE : payType);
    setConfiguringChannel({ ...channel, payTypes: channel.type === 'epay' && payType ? [payType] : channel.payTypes, config });
    onChannelConfigOpen();
  };

  const updateEpayPayType = (value: string) => {
    setConfiguringChannel(channel => channel ? { ...channel, payTypes: value ? [value] : [] } : null);
  };

  const updateChannelField = (key: string, value: string) => {
    setConfiguringChannel(channel => channel ? { ...channel, config: { ...channel.config, [key]: value } } : null);
  };

  const editingChannel = paymentChannels.some(channel => channel.id === configuringChannel?.id);

  const saveChannelConfig = (persist = false) => {
    if (!configuringChannel) return;
    const name = (configuringChannel.name ?? '').trim();
    if (!name) {
      showApiFailure(editingChannel ? tr("编辑支付渠道") : tr("添加支付渠道"), { code: 400, msg: tr("请输入渠道名称") });
      return;
    }
    if (Array.from(name).length > 100) {
      toast.error(tr("渠道名称不能超过 100 个字符"));
      return;
    }
    if (paymentChannels.some(channel => channel.id !== configuringChannel.id && channel.name?.trim() === name)) {
      toast.error(tr("渠道名称不能重复"));
      return;
    }
    const missing = (CHANNEL_FIELDS[configuringChannel.type] ?? [])
      .filter(field => field.required && !configuringChannel.config?.[field.key]?.trim());
    if (missing.length > 0) {
      toast.error(tr("请填写{0}", missing.map(field => field.label).join(tr("、"))));
      return;
    }
    if (configuringChannel.type === 'epay' && epayPayTypeSelection === CUSTOM_EPAY_PAY_TYPE) {
      const value = configuringChannel.payTypes?.[0]?.trim();
      if (!value || Array.from(value).length > MAX_PAY_TYPE_LENGTH) {
        toast.error(tr("請輸入 1 至 {0} 個字符的自定義付款方式值", MAX_PAY_TYPE_LENGTH));
        return;
      }
    }
    if (configuringChannel.type === 'tokenpay' && Array.from((configuringChannel.config?.currency || '').trim()).length > MAX_PAY_TYPE_LENGTH) {
      toast.error(tr("TokenPay 币种不能超过 {0} 个字符", MAX_PAY_TYPE_LENGTH));
      return;
    }
    if (configuringChannel.type === 'wechatnative' && new TextEncoder().encode(configuringChannel.config?.apiV3Key?.trim() ?? '').length !== 32) {
      toast.error(tr("APIv3 密钥应为 32 个字符"));
      return;
    }
    if (configuringChannel.type === 'cryptomus') {
      const currency = (configuringChannel.config?.currency || 'CNY').trim().toUpperCase();
      const rate = Number(configuringChannel.config?.rate);
      if (currency !== 'CNY' && !(rate > 0)) {
        toast.error(tr("账单币种不是 CNY 时需要填写大于 0 的汇率"));
        return;
      }
    }
    const feeRate = configuringChannel.config?.feeRate;
    if (feeRate !== undefined && feeRate !== '' && !(Number(feeRate) >= 0 && Number(feeRate) <= 100)) {
      toast.error(tr("费率需在 0～100 之间"));
      return;
    }
    const updatedChannel = { ...configuringChannel, name };
    const channels = editingChannel
      ? paymentChannels.map(channel => channel.id === updatedChannel.id ? updatedChannel : channel)
      : [...paymentChannels, updatedChannel];
    void finishPaymentEdit(channels, onChannelConfigClose, persist);
  };

  const showTransparentUrls = TRANSPARENT_THEME_POLICIES.includes(configs.theme_policy);

  const handleSave = async (section: ConfigItem['section'], values = configs) => {
    if (loading || loadFailed || savingSection !== null) return;
    const changedKeys = CONFIG_ITEMS
      .filter(item => item.section === section && item.type !== 'readonly')
      .map(item => item.key)
      .filter(key => key in values && values[key] !== originalConfigs[key]);
    const configsToSave = Object.fromEntries(changedKeys.map(key => [key, values[key]]));

    for (const item of CONFIG_ITEMS) {
      const value = configsToSave[item.key];
      if (item.type === 'positiveInteger' && value && (!/^\d+$/.test(value) || Number(value) < 1 || Number(value) > item.max)) {
        toast.error(tr("{0}须为 1 至 {1} 之间的整数", item.label, item.max));
        return;
      }
    }
    const percent = configsToSave.invite_commission_percent;
    if (percent !== undefined && (!/^\d{1,3}(?:\.\d{1,2})?$/.test(percent) || Number(percent) > 100)) {
      toast.error(tr("返佣比例须在 0 至 100 之间，最多两位小数"));
      return;
    }
    const minimum = configsToSave.payment_min_amount?.trim();
    if (minimum && (!/^\d+(?:\.\d{1,2})?$/.test(minimum) || Number(minimum) > 99999999.99)) {
      toast.error(tr("最小充值金额须在 0 至 99999999.99 元之间，最多两位小数"));
      return;
    }

    if (changedKeys.length === 0) {
      toast(tr("没有可保存的配置"));
      return true;
    }

    setSavingSection(section);
    try {
      const response = await updateConfigs(configsToSave);
      if (response.code === 0) {
        toast.success(tr("配置保存成功"));
        if (showTransparentUrls && changedKeys.some(key => key === 'theme_policy' || key.startsWith('transparent_theme_'))
          && !(configs.transparent_theme_landscape_url || '').trim() && !(configs.transparent_theme_portrait_url || '').trim()) {
          toast(tr("还没有配置透明主题背景图 URL，透明主题暂时不会生效，将继续显示经典主题"), { icon: <ToastWarningIcon />, duration: 6000 });
        }
        
        clearConfigCache(changedKeys.includes('invite_register_policy') ? [...changedKeys, 'invite_enabled'] : changedKeys);
        
        setOriginalConfigs(previous => ({ ...previous, ...configsToSave }));
        
        // 如果应用名称发生变化，立即更新网站配置
        if (changedKeys.includes('app_name')) {
          saveSiteName(configsToSave.app_name);
        }
        
        // 触发配置更新事件，通知其他组件
        window.dispatchEvent(new CustomEvent('configUpdated', { 
          detail: { changedKeys } 
        }));
        return true;
      } else {
        showApiFailure(tr("保存"), response);
      }
    } catch (error) {
      showApiFailure(tr("保存"), { msg: tr("请求出错，请重试") });
    } finally {
      setSavingSection(null);
    }
  };



  // 检查配置项是否应该显示（依赖检查）
  const shouldShowItem = (item: ConfigItem): boolean => {
    if (!item.dependsOn || !item.dependsValues) {
      return true;
    }
    // 依赖的配置项自己也被隐藏时（例如验证码关闭后「验证码类型」被隐藏），依赖它的项一并隐藏
    const parent = CONFIG_ITEMS.find(candidate => candidate.key === item.dependsOn);
    if (parent && !shouldShowItem(parent)) {
      return false;
    }
    return item.dependsValues.includes(configs[item.dependsOn] || parent?.defaultValue || '');
  };

  // 渲染不同类型的配置项
  const renderConfigItem = (item: ConfigItem) => {
    const isChanged = configs[item.key] !== originalConfigs[item.key];
    
    switch (item.type) {
      case 'positiveInteger':
        return (
          <StepNumberInput aria-label={item.label} size="sm" variant="bordered"
            min={1} max={item.max} step={1} placeholder={item.placeholder}
            classNames={{ input: "text-sm", inputWrapper: isChanged ? "border-warning-300 data-[hover=true]:border-warning-400" : "" }}
            value={configs[item.key] ?? ''} onValueChange={value => handleConfigChange(item.key, value)} />
        );
      case 'input':
        return (
          <Input autoComplete="off" aria-label={item.label}
            type={item.secret ? 'password' : undefined}
            value={configs[item.key] || ''}
            onChange={(e) => handleConfigChange(item.key, e.target.value)}
            placeholder={item.placeholder}
            variant="bordered"
            size="sm"
            classNames={{
              input: "text-sm",
              inputWrapper: isChanged 
                ? "border-warning-300 data-[hover=true]:border-warning-400" 
                : ""
            }}
          />
        );

      case 'textarea':
        return (
          <Textarea autoComplete="off"
            aria-label={item.label}
            value={configs[item.key] || ''}
            onChange={(e) => handleConfigChange(item.key, e.target.value)}
            placeholder={item.placeholder}
            variant="bordered"
            size="sm"
            disableAutosize
            rows={4}
            classNames={{
              input: "h-24 min-h-[calc(2rem-4px)] resize-y px-2 py-1 text-sm",
              inputWrapper: isChanged
                ? "p-0 border-warning-300 data-[hover=true]:border-warning-400"
                : "p-0"
            }}
          />
        );

      case 'switch':
        return (
          <Switch
            isSelected={configs[item.key] === 'true'}
            onValueChange={(checked) => handleConfigChange(item.key, checked ? 'true' : 'false')}
            color="primary"
            size="sm"
            aria-label={item.label}
            classNames={{
              base: item.section === 'invitation' ? "" : "lg:ms-7",
              wrapper: `settings-switch-track ${isChanged ? "border-warning-300" : ""}`,
              thumb: "settings-switch-thumb"
            }}
          />
        );

      case 'select':
        return (
          <Select
            // 没有配置过、或配置的是旧版本留下的取值（如主题策略原来的 system/light/dark）时，显示为该项的默认选项
            selectedKeys={(() => {
              const current = configs[item.key];
              if (item.options?.some(option => option.value === current)) return [current];
              return item.defaultValue ? [item.defaultValue] : current ? [current] : [];
            })()}
            onSelectionChange={(keys) => {
              const selectedKey = Array.from(keys)[0] as string;
              if (selectedKey) {
                handleConfigChange(item.key, selectedKey);
              }
            }}
            placeholder={tr("请选择{0}", item.label)}
            aria-label={item.label}
            variant="bordered"
            size="sm"
            classNames={{
              trigger: isChanged 
                ? "border-warning-300 data-[hover=true]:border-warning-400" 
                : ""
            }}
          >
            {item.options?.map((option) => (
              <SelectItem 
                key={option.value}
                description={option.description}
              >
                {option.label}
              </SelectItem>
            )) || []}
          </Select>
        );

      case 'time':
        return (
          <ResetTimeSelect
            label={item.label}
            value={configs[item.key] || '00:00'}
            onChange={value => handleConfigChange(item.key, value)}
            isChanged={isChanged}
          />
        );

      case 'paymentChannels':
        return (
          <div />
        );

      case 'readonly':
        return (
          <div className="px-3 py-2 rounded-medium border border-default-200 bg-default-50 dark:bg-white/[0.03] text-sm text-default-600">
            {configs[item.key] || tr("未获取")}
          </div>
        );

      default:
        return null;
    }
  };

  if (loading) return null;

  if (loadFailed) {
    return (
      <div className="flex min-h-[400px] flex-col items-center justify-center gap-3 p-4">
        <InlineError message={tr("无法加载站点设置，请重新加载后再编辑。")} retryLabel={tr("重新加载")} onRetry={loadConfigs} />
      </div>
    );
  }

  return (
      <div className="settings-page w-full p-4 space-y-3.5">
        {CONFIG_SECTIONS.map((section) => {
          const items = CONFIG_ITEMS.filter(item => item.section === section.key);
          const visibleItems = items.filter(shouldShowItem);
          if (visibleItems.length === 0) return null;
          const sectionHasChanges = visibleItems.some(item => configs[item.key] !== originalConfigs[item.key]);
          const nodeResetTime = items.find(item => item.key === 'node_traffic_reset_time');

          // 一行配置：左边标签（有说明的带问号提示），右边控件；多行文本框独占整行，不显示左侧标签
          const renderRow = (item: ConfigItem, pairedItem?: ConfigItem) => item.type === 'textarea' ? (
            <div key={item.key} className="pt-[7px]">{renderConfigItem(item)}</div>
          ) : (
            <div key={item.key} className="grid grid-cols-1 lg:grid-cols-2 gap-x-0 gap-y-1.5 items-center py-[7px]">
              <div>
                {pairedItem ? (
                  <span className="text-sm font-semibold text-foreground">{tr("流量重置")}</span>
                ) : item.description ? (
                  <HelpTooltip content={item.description}><span className="text-sm font-semibold text-foreground">{item.label}</span></HelpTooltip>
                ) : (
                  <label className="text-sm font-semibold text-foreground">{item.label}</label>
                )}
              </div>
              {pairedItem ? (
                <div>
                  <Select
                    aria-label={tr("流量重置")}
                    size="sm"
                    variant="bordered"
                    disallowEmptySelection
                    selectedKeys={[showCustomNodeReset ? 'custom' : configs.node_traffic_reset_day]}
                    onSelectionChange={keys => {
                      const value = Array.from(keys)[0];
                      if (typeof value !== 'string') return;
                      setCustomNodeReset(value === 'custom');
                      if (value !== 'custom') {
                        setConfigs(previous => ({ ...previous, node_traffic_reset_day: value, node_traffic_reset_time: '00:00' }));
                      }
                    }}
                    classNames={{ trigger: configs[item.key] !== originalConfigs[item.key] ||
                      configs[pairedItem.key] !== originalConfigs[pairedItem.key] ? 'border-warning-300 data-[hover=true]:border-warning-400' : '' }}
                  >
                    {[{ value: 'custom', label: tr("自定义") }, ...resetDayOptions.slice(0, lastResetDay)].map(option => (
                      <SelectItem key={option.value}>{option.label}</SelectItem>
                    ))}
                  </Select>
                </div>
              ) : (
                <div className="flex w-full min-w-0">{renderConfigItem(item)}</div>
              )}
              {pairedItem && (
                <div className="lg:col-span-2">
                  <Collapse isOpen={showCustomNodeReset}>
                    <div className="grid grid-cols-1 lg:grid-cols-2 gap-x-0 gap-y-1.5 items-center pt-2">
                      <span className="text-sm font-semibold text-foreground">{tr("节点流量重置")}</span>
                      <div className="grid grid-cols-[minmax(0,1fr)_minmax(0,2fr)] items-start gap-2">
                        {renderConfigItem(item)}
                        {renderConfigItem(pairedItem)}
                      </div>
                    </div>
                  </Collapse>
                </div>
              )}
            </div>
          );

          return (
            <Card key={section.key}
              onKeyDownCapture={section.key === 'payment'
                ? saveShortcut(() => handleSave('payment'), !sectionHasChanges || savingSection !== null)
                : undefined}
              className={section.key === 'payment' ? 'settings-panel management-page' : 'settings-panel'}>
              <CardHeader className="min-h-14 px-4 sm:px-6 py-3 border-b border-default-200">
                <h2 className="text-base font-semibold text-foreground">{section.title}</h2>
              </CardHeader>
              <CardBody className="px-4 sm:px-6 py-4 sm:pb-6 gap-0">
                {section.key === 'payment' ? (
                  <>
                    <div className="dialog-form payment-channel-form grid grid-cols-1 lg:grid-cols-2 gap-y-1.5 items-center py-[7px]">
                      <div><HelpTooltip content={tr("订单金额低于该数值时不允许创建支付订单，单位为元")}><span className="text-sm font-semibold text-foreground">{tr("最小充值金额")}</span></HelpTooltip></div>
                      <UnitField unit={tr("元")}>
                        <Input aria-label={tr("最小充值金额")} size="sm" autoComplete="off" variant="bordered" value={configs.payment_min_amount || ''} onValueChange={(value) => handleConfigChange('payment_min_amount', value)} placeholder="10.00" />
                      </UnitField>
                    </div>
                    <div className="flex flex-wrap gap-3.5 pt-[7px] pb-3.5">
                      <Button size="sm" className="h-8 rounded-md border px-4 text-sm" variant="bordered" onPress={addPaymentChannel} startContent={<FileAddOutlined />}>{tr("添加支付渠道")}</Button>
                      <Button size="sm" className="h-8 rounded-md border px-4 text-sm" variant="bordered" onPress={openPaymentJson} startContent={<EditOutlined />}>{tr("编辑支付设置 JSON")}</Button>
                    </div>
                    <div className="settings-table-scroll">
                      <RowReorder items={paymentChannels} onMove={movePaymentChannel} disabled={paymentChannels.length < 2 || isPaymentJsonOpen || savingSection === 'payment'}>
                        <Table removeWrapper isKeyboardNavigationDisabled aria-label={tr("支付渠道列表")} classNames={{ base: "w-full", th: "management-table-heading px-4", td: "management-table-cell px-4", table: "w-full table-fixed", emptyWrapper: "h-[166px] p-0" }}>
                          <TableHeader>
                            <TableColumn className="w-[18.25%]">{tr("排序")}</TableColumn>
                            <TableColumn className="w-[18.25%]">{tr("类型")}</TableColumn>
                            <TableColumn className="w-[18.25%]">{tr("名称")}</TableColumn>
                            <TableColumn className="w-[27%]">{tr("是否启用")}</TableColumn>
                            <TableColumn className="w-[18.25%]">{tr("操作")}</TableColumn>
                          </TableHeader>
                          <TableBody emptyContent={<EmptyState className="py-0" />}>
                            {paymentChannels.map(channel => (
                              <TableRow key={channel.id}>
                                <TableCell><RowReorderHandle id={channel.id} name={channel.name} /></TableCell>
                                <TableCell>{PAYMENT_TYPES.some(type => type.value === channel.type) ? channel.type : tr("{0}（暂不支持）", channel.type)}</TableCell>
                                <TableCell className="max-w-60 truncate" title={channel.name}>{channel.name || tr("未命名渠道")}</TableCell>
                                <TableCell>{channel.enabled ? tr("是") : tr("否")}</TableCell>
                                <TableCell>
                                  <div className="flex items-center gap-2">
                                    <Button isIconOnly size="sm" variant="bordered" aria-label={tr("编辑 {0}", channel.name)} title={tr("编辑")} onPress={() => openChannelConfig(channel)}><EditOutlined /></Button>
                                    <Button isIconOnly size="sm" variant="bordered" aria-label={tr("删除 {0}", channel.name)} title={tr("删除")} onPress={() => setChannelToDelete(channel)}><DeleteOutlined /></Button>
                                  </div>
                                </TableCell>
                              </TableRow>
                            ))}
                          </TableBody>
                        </Table>
                      </RowReorder>
                    </div>
                  </>
                ) : section.key === 'invitation' ? (
                  <>
                    {items.map(item => item.type === 'select' ? renderRow(item) : item.type === 'switch' ? (
                      <div key={item.key} className="flex items-center justify-between gap-3 py-[7px] text-sm font-semibold">
                        {item.description ? <HelpTooltip content={item.description}>{item.label}</HelpTooltip> : item.label}
                        {renderConfigItem(item)}
                      </div>
                    ) : (
                      <StepNumberInput key={item.key} label={item.label} labelPlacement="outside-top" size="sm" variant="bordered"
                        className="pt-[7px]" inputMode="decimal" min={0} max={100} step={0.01} unit="%"
                        value={configs[item.key] ?? '0'} onValueChange={value => handleConfigChange(item.key, value)} />
                    ))}
                  </>
                ) : (
                  <>
                    {items.filter(item => item.type !== 'paymentChannels').map(item => {
                      if (item === nodeResetTime) return null;
                      if (item.key === 'node_traffic_reset_day') return renderRow(item, nodeResetTime);
                      if (!item.dependsOn) return renderRow(item);
                      return (
                        <Collapse key={item.key} isOpen={shouldShowItem(item)}>
                          {renderRow(item)}
                        </Collapse>
                      );
                    })}
                  </>
                )}
                <div className={section.key === 'basic' ? "flex justify-end pt-[7px]" : "flex justify-end pt-3.5"}>
                  <Button
                    size="sm"
                    color="primary"
                    className="h-8 min-w-16 rounded-md text-sm"
                    aria-keyshortcuts={section.key === "payment" ? "Control+S Meta+S" : undefined}
                    onPress={() => handleSave(section.key)}
                    isLoading={savingSection === section.key}
                    isDisabled={!sectionHasChanges || savingSection !== null}
                  >
                    {tr("保 存")}
                  </Button>
                </div>
              </CardBody>
            </Card>
          );
        })}
        <ConfirmDialog
          isOpen={channelToDelete !== null}
          onOpenChange={(open) => { if (!open) setChannelToDelete(null); }}
          title={tr("删除支付方式")}
          message={tr("你确定要删除 {0} 吗？", channelToDelete?.name || tr("未命名渠道"))}
          onConfirm={confirmDeletePaymentChannel}
        />

        <Modal isOpen={isPaymentJsonOpen} isDismissable={savingSection !== "payment"} isKeyboardDismissDisabled={savingSection === "payment"} onClose={onPaymentJsonClose} size="5xl"
          classNames={{ base: 'payment-json-modal', backdrop: 'bg-black/50' }}
          scrollBehavior="inside" backdrop="opaque" placement="center" hideCloseButton>
          <ModalContent onKeyDownCapture={saveShortcut(() => applyPaymentJson(true), savingSection !== null)}>
            <ModalHeader>{tr("JSON 编辑")}</ModalHeader>
            <ModalBody className="min-h-0 gap-2 py-0">
              <JsonEditor
                ariaLabel={tr("支付设置 JSON")}
                error={paymentJsonError}
                className="min-h-0 flex-1 bg-default-100/25 focus-within:border-default-400"
                value={paymentJsonDraft}
                onChange={(value) => { setPaymentJsonDraft(value); setPaymentJsonError(''); }}
              />
            </ModalBody>
            <ModalFooter>
              <Button className="dialog-btn" size="sm" variant="bordered" isDisabled={savingSection === "payment"} onPress={onPaymentJsonClose}>{tr("取消")}</Button>
              <Button className="dialog-btn" size="sm" color="primary" aria-keyshortcuts="Control+S Meta+S" isLoading={savingSection === "payment"} onPress={() => applyPaymentJson()}>{tr("确定")}</Button>
            </ModalFooter>
          </ModalContent>
        </Modal>

        <Modal isOpen={isChannelConfigOpen} isDismissable={savingSection !== "payment"} isKeyboardDismissDisabled={savingSection === "payment"} onClose={onChannelConfigClose}
          classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}
          scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton>
          <ModalContent onKeyDownCapture={saveShortcut(editingChannel ? () => saveChannelConfig(true) : undefined, savingSection !== null)}>
            <ModalHeader>{editingChannel ? tr("编辑支付渠道") : tr("添加支付渠道")}</ModalHeader>
            <ModalBody className="py-0">
              <div className="dialog-form payment-channel-form flex flex-col gap-4">
                <Input labelPlacement="outside-top" size="sm" variant="bordered" autoComplete="off"
                  label={tr("名称")} placeholder={tr("名称不能重复，且不能为空。")} isRequired
                  value={configuringChannel?.name || ''}
                  onValueChange={(name) => setConfiguringChannel(channel => channel ? { ...channel, name } : null)}
                />
                <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                  size="sm" variant="bordered" label={tr("类型")} disallowEmptySelection
                  selectedKeys={configuringChannel ? [configuringChannel.type] : []}
                  onSelectionChange={(keys) => {
                    const type = PAYMENT_TYPES.find(option => keys !== 'all' && keys.has(option.value));
                    if (type) setConfiguringChannel(channel => channel ? { ...channel, type: type.value } : null);
                  }}>
                  {PAYMENT_TYPES.map(type => <SelectItem key={type.value}>{type.value}</SelectItem>)}
                </Select>
                <Switch size="sm" classNames={{ base: 'm-0 w-full max-w-none flex-row-reverse justify-between p-0',
                  wrapper: 'settings-switch-track m-0',
                  thumb: 'settings-switch-thumb',
                  label: 'ms-0 text-sm font-semibold text-foreground' }}
                  isSelected={configuringChannel?.enabled ?? false}
                  onValueChange={(enabled) => setConfiguringChannel(channel => channel ? { ...channel, enabled } : null)}>
                  {tr("启用")}
                </Switch>
                {configuringChannel && (CHANNEL_FIELDS[configuringChannel.type] ?? []).map(field => (
                  <Input key={`${configuringChannel.type}-${field.key}`} labelPlacement="outside-top"
                    size="sm" variant="bordered" autoComplete="off"
                    label={field.help ? <HelpTooltip content={field.help}>{field.label}</HelpTooltip> : field.label}
                    placeholder={field.placeholder}
                    type={field.password ? 'password' : 'text'}
                    isRequired={field.required}
                    value={configuringChannel.config?.[field.key] || ''}
                    onValueChange={(value) => updateChannelField(field.key, value)}
                  />
                ))}
                <Input labelPlacement="outside-top" size="sm" variant="bordered" autoComplete="off"
                  label={tr("回调 Host")}
                  placeholder={tr("示例：https://xxx.com，留空则使用用户访问的域名")}
                  value={configuringChannel?.config?.callbackHost || ''}
                  onValueChange={(value) => updateChannelField('callbackHost', value)}
                />
                <div>
                  <FieldLabel tip={tr("用户充值时额外支付的手续费比例，例如 3 表示充值 100 元需付 103 元，钱包到账 100 元")}>{tr("费率")}</FieldLabel>
                  <StepNumberInput aria-label={tr("费率（%）")} size="sm" variant="bordered" autoComplete="off"
                    inputMode="decimal" min={0} max={100} step={0.01} unit="%"
                    value={configuringChannel?.config?.feeRate ?? '0.0'}
                    onValueChange={(value) => updateChannelField('feeRate', value)}
                  />
                </div>
                {configuringChannel?.type === 'epay' && (
                  <EPayPaymentOptions selection={epayPayTypeSelection}
                    onChange={(selection) => {
                      setEpayPayTypeSelection(selection);
                      updateEpayPayType(selection === CUSTOM_EPAY_PAY_TYPE ? '' : selection ?? '');
                    }}
                    customValue={configuringChannel.payTypes?.[0] ?? ''}
                    onCustomChange={updateEpayPayType}
                  />
                )}
              </div>
            </ModalBody>
            <ModalFooter>
              <Button className="dialog-btn" size="sm" variant="bordered" isDisabled={savingSection === "payment"} onPress={onChannelConfigClose}>{tr("取消")}</Button>
              <Button className="dialog-btn" size="sm" color="primary" aria-keyshortcuts={editingChannel ? "Control+S Meta+S" : undefined} isLoading={savingSection === "payment"} onPress={() => saveChannelConfig()}>{editingChannel ? tr("保存") : tr("确定")}</Button>
            </ModalFooter>
          </ModalContent>
        </Modal>
      </div>
    
  );
} 
