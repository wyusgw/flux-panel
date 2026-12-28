import { isLanguage, languages, translateIn, tr, type Language } from "../i18n/index.ts";
import { HEADER_COLUMN_CLASS, HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";
import { Collapse } from "@/components/collapse";
import { InfoCircleFilled } from "@/components/ant-icons";
import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button } from "@heroui/button";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Input, Textarea } from "@heroui/input";
import { Switch } from "@heroui/switch";
import { Table, TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import toast from 'react-hot-toast';
import { getConfigs, updateConfigs, testTelegramNotify, getDeviceGroupList, updateDeviceGroupOfflineConfig } from '@/api';
import { isAdmin } from '@/utils/auth';
import { showApiFailure } from '@/components/error-dialog';
import { HelpTooltip } from '@/components/help-tooltip';
import { EmptyState } from "@/components/empty-state";

const SWITCH_CLASSES = {
  base: 'shrink-0 align-middle',
  wrapper: 'settings-switch-track m-0',
  thumb: 'settings-switch-thumb',
};

// HeroUI 把 id 传给外层 label，外部标签需要关联内部的复选框。
const switchInputRef = (id?: string) => (input: HTMLInputElement | null) => {
  if (input && id) input.id = id;
};

const ACTION_BUTTON = 'h-8 rounded-md px-4 text-sm';

function OfflineDuration({ id, label, enabled, seconds, min, onToggle, onSecondsChange }: {
  id?: string;
  label: string;
  enabled: boolean;
  seconds: string;
  min?: number;
  onToggle: (enabled: boolean) => void;
  onSecondsChange: (seconds: string) => void;
}) {
  return (
    <div className="flex min-w-0 items-center gap-2">
      <Switch ref={switchInputRef(id)} aria-labelledby={id ? id + "Label" : undefined} aria-label={label} classNames={SWITCH_CLASSES} size="sm" isSelected={enabled} onValueChange={onToggle} />
      <Input
        aria-label={tr("{0}秒数", label)} autoComplete="off" type="number" min={min}
        isDisabled={!enabled} value={seconds} onValueChange={onSecondsChange}
        variant="bordered" size="sm"
        classNames={{
          base: 'min-w-0 max-w-[215px] data-[disabled=true]:opacity-100 data-[disabled=true]:pointer-events-auto data-[disabled=true]:cursor-not-allowed',
          mainWrapper: enabled ? undefined : 'pointer-events-none',
          inputWrapper: `overflow-hidden py-0 pr-0 ${enabled ? '' : '!bg-default-100 dark:!bg-[#2a2a2a]'}`,
          input: 'text-sm disabled:!text-default-400',
          innerWrapper: 'gap-0',
        }}
        endContent={<span className="flex h-full w-9 shrink-0 items-center justify-center border-l border-default-300 bg-default-100 text-sm text-default-500 dark:bg-[#2a2a2a]">{tr("秒")}</span>}
      />
    </div>
  );
}

interface TemplateMeta {
  key: string;
  title: string;
  placeholders: string;
  note?: string;
  defaultValue: string;
}

const TEMPLATE_META: TemplateMeta[] = [
  { key: 'telegram_tpl_payment_success', title: tr("充值成功"), placeholders: tr("{amount} 充值金额　{balance} 当前余额"), defaultValue: '金额：¥{amount}\n当前余额：¥{balance}' },
  { key: 'telegram_tpl_device_offline', title: tr("设备离线"), placeholders: tr("{name} 设备名称"), defaultValue: '设备「{name}」已离线' },
  { key: 'telegram_tpl_device_online', title: tr("设备恢复在线"), placeholders: tr("{name} 设备名称"), defaultValue: '设备「{name}」已恢复在线' },
  { key: 'telegram_tpl_renew_success', title: tr("自动续费成功"), placeholders: tr("{amount} 扣款金额"), defaultValue: '扣款金额：¥{amount}' },
  { key: 'telegram_tpl_renew_failed', title: tr("自动续费失败"), placeholders: tr("{reason} 失败原因"), defaultValue: '原因：{reason}' },
  { key: 'telegram_tpl_expiry_reminder', title: tr("套餐到期提醒"), placeholders: tr("{days} 距到期天数"), defaultValue: '您的套餐将于 {days} 天后到期，请及时续费' },
  { key: 'telegram_tpl_flow_reminder', title: tr("流量即将用尽提醒"), placeholders: tr("{percent} 已用流量百分比"), note: tr("发送时会附上已用流量与套餐总量，以及已用规则数与上限。"), defaultValue: '您的套餐流量已使用 {percent}%，即将用尽，请留意' },
];

const InfoIcon = () => (
  <InfoCircleFilled className="size-6 shrink-0 text-primary" />
);

interface GroupOverrideForm {
  graceEnabled: boolean;
  graceSeconds: string;
  retainEnabled: boolean;
  retainSeconds: string;
}

interface DeviceGroupRow {
  id: number;
  name: string;
}

// 各配置块「实际会提交的内容」的快照，用来判断有没有未保存的修改。
// 空值按保存时的回退值计算：清空输入框只有在回退后的值和已保存的值不同时才算修改
const telegramSnapshot = (enabled: boolean, token: string, webhookUrl: string) =>
  JSON.stringify([enabled, token, webhookUrl]);

const offlineGlobalSnapshot = (graceEnabled: boolean, graceSeconds: string, retainEnabled: boolean, retainSeconds: string) =>
  JSON.stringify([graceEnabled, graceSeconds || '20', retainEnabled, retainSeconds || '86400']);

const offlineGroupsSnapshot = (overrides: Record<number, GroupOverrideForm>) =>
  JSON.stringify(Object.keys(overrides).map(id => {
    const o = overrides[Number(id)];
    return [id, o.graceEnabled, o.graceSeconds, o.retainEnabled, o.retainSeconds];
  }));

const templatesSnapshot = (templates: Record<string, string>, expiryDays: string, flowPercent: string, hour: string, language: Language) =>
  JSON.stringify([language, TEMPLATE_META.map(t => templates[t.key]), expiryDays || '7', flowPercent || '90', hour || '9']);

type SnapshotKey = 'telegram' | 'offlineGlobal' | 'offlineGroups' | 'templates';

export default function PushNotificationPage() {
  const navigate = useNavigate();
  const [loading, setLoading] = useState(true);

  // Telegram Bot 推送通道
  const [telegramEnabled, setTelegramEnabled] = useState(false);
  const [telegramToken, setTelegramToken] = useState('');
  const [telegramUsername, setTelegramUsername] = useState('');
  const [telegramWebhookUrl, setTelegramWebhookUrl] = useState('');
  const [telegramSaving, setTelegramSaving] = useState(false);
  const [telegramTesting, setTelegramTesting] = useState(false);

  // 设备离线通知：全局默认设置
  const [graceEnabled, setGraceEnabled] = useState(false);
  const [graceSeconds, setGraceSeconds] = useState('20');
  const [retainEnabled, setRetainEnabled] = useState(false);
  const [retainSeconds, setRetainSeconds] = useState('86400');

  // 设备离线通知：按设备组覆盖设置
  const [groups, setGroups] = useState<DeviceGroupRow[]>([]);
  const [groupOverrides, setGroupOverrides] = useState<Record<number, GroupOverrideForm>>({});
  const [offlineSaving, setOfflineSaving] = useState(false);

  // 消息模板与提醒阈值/时间
  const [notificationLanguage, setNotificationLanguage] = useState<Language>("zh-CN");
  const [templates, setTemplates] = useState<Record<string, string>>({});
  const [expiryReminderDays, setExpiryReminderDays] = useState('7');
  const [flowReminderPercent, setFlowReminderPercent] = useState('90');
  const [reminderHour, setReminderHour] = useState('9');
  const [templatesSaving, setTemplatesSaving] = useState(false);

  // 已保存内容的快照；加载失败时没有快照，不算有修改，避免把页面默认值当成修改保存上去
  const [savedSnapshots, setSavedSnapshots] = useState<Partial<Record<SnapshotKey, string>>>({});

  useEffect(() => {
    if (!isAdmin()) {
      toast.error(tr("权限不足，只有管理员可以访问此页面"));
      navigate('/dashboard', { replace: true });
      return;
    }
    loadAll();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [navigate]);

  const loadAll = async () => {
    setLoading(true);
    try {
      const [configRes, groupRes] = await Promise.all([getConfigs(), getDeviceGroupList()]);

      if (configRes.code === 0) {
        const c = configRes.data || {};
        const language = isLanguage(c.telegram_notification_language) ? c.telegram_notification_language : "zh-CN";
        setNotificationLanguage(language);
        const loadedTemplates = Object.fromEntries(TEMPLATE_META.map(t => [t.key, c[t.key] || '']));
        setSavedSnapshots(prev => ({
          ...prev,
          telegram: telegramSnapshot(c.telegram_enabled === 'true', c.telegram_bot_token || '', c.telegram_webhook_url || ''),
          offlineGlobal: offlineGlobalSnapshot(c.device_offline_grace_enabled === 'true', c.device_offline_grace_seconds || '20', c.device_offline_retain_enabled === 'true', c.device_offline_retain_seconds || '86400'),
          templates: templatesSnapshot(loadedTemplates, c.telegram_expiry_reminder_days || '7', c.telegram_flow_reminder_percent || '90', c.telegram_reminder_hour || '9', language),
        }));
        setTelegramEnabled(c.telegram_enabled === 'true');
        setTelegramToken(c.telegram_bot_token || '');
        setTelegramUsername(c.telegram_bot_username || '');
        setTelegramWebhookUrl(c.telegram_webhook_url || '');
        setGraceEnabled(c.device_offline_grace_enabled === 'true');
        setGraceSeconds(c.device_offline_grace_seconds || '20');
        setRetainEnabled(c.device_offline_retain_enabled === 'true');
        setRetainSeconds(c.device_offline_retain_seconds || '86400');
        setTemplates(loadedTemplates);
        setExpiryReminderDays(c.telegram_expiry_reminder_days || '7');
        setFlowReminderPercent(c.telegram_flow_reminder_percent || '90');
        setReminderHour(c.telegram_reminder_hour || '9');
      } else {
        toast.error(tr(configRes.msg || "获取配置失败"));
      }

      if (groupRes.code === 0) {
        // 链式出口设备组没有自己的物理设备，不存在"离线"这回事，不出现在覆盖表格里
        const list = (groupRes.data || []).filter((g: any) => g.direction !== 'chain');
        setGroups(list.map((g: any) => ({ id: g.id, name: g.name })));
        const overrides: Record<number, GroupOverrideForm> = {};
        list.forEach((g: any) => {
          overrides[g.id] = {
            graceEnabled: !!g.offlineGraceEnabled,
            graceSeconds: g.offlineGraceSeconds != null ? String(g.offlineGraceSeconds) : '',
            retainEnabled: !!g.offlineRetainEnabled,
            retainSeconds: g.offlineRetainSeconds != null ? String(g.offlineRetainSeconds) : ''
          };
        });
        setGroupOverrides(overrides);
        setSavedSnapshots(prev => ({ ...prev, offlineGroups: offlineGroupsSnapshot(overrides) }));
      }
    } catch (error) {
      toast.error(tr("加载配置失败"));
    } finally {
      setLoading(false);
    }
  };

  const saveTelegramChannel = async () => {
    setTelegramSaving(true);
    try {
      const res = await updateConfigs({
        telegram_enabled: telegramEnabled ? 'true' : 'false',
        telegram_bot_token: telegramToken,
        telegram_webhook_url: telegramWebhookUrl
      });
      if (res.code === 0) {
        toast.success(tr("通道配置已保存"));
        loadAll();
      } else {
        showApiFailure(tr("保存"), res);
      }
    } catch (error) {
      showApiFailure(tr("保存"), { msg: tr("请求出错，请重试") });
    } finally {
      setTelegramSaving(false);
    }
  };

  const handleTestTelegram = async () => {
    setTelegramTesting(true);
    try {
      const res = await testTelegramNotify();
      if (res.code === 0) {
        toast.success(tr("测试消息已发送，请查看 Telegram"));
      } else {
        toast.error(tr(res.msg || "发送失败"));
      }
    } catch (error) {
      toast.error(tr("发送失败，请重试"));
    } finally {
      setTelegramTesting(false);
    }
  };

  const updateGroupOverride = (id: number, patch: Partial<GroupOverrideForm>) => {
    setGroupOverrides(prev => ({ ...prev, [id]: { ...prev[id], ...patch } }));
  };

  const resetTemplate = (key: string) => {
    setTemplates(prev => ({ ...prev, [key]: '' }));
  };

  const currentTemplatesSnapshot = templatesSnapshot(templates, expiryReminderDays, flowReminderPercent, reminderHour, notificationLanguage);

  const saveTemplates = async () => {
    setTemplatesSaving(true);
    try {
      const res = await updateConfigs({
        ...templates,
        telegram_notification_language: notificationLanguage,
        telegram_expiry_reminder_days: expiryReminderDays || '7',
        telegram_flow_reminder_percent: flowReminderPercent || '90',
        telegram_reminder_hour: reminderHour || '9',
      });
      if (res.code === 0) {
        toast.success(tr("消息模板与提醒设置已保存"));
        setSavedSnapshots(prev => ({ ...prev, templates: currentTemplatesSnapshot }));
      } else {
        showApiFailure(tr("保存"), res);
      }
    } catch (error) {
      showApiFailure(tr("保存"), { msg: tr("请求出错，请重试") });
    } finally {
      setTemplatesSaving(false);
    }
  };

  const saveOfflineConfig = async () => {
    setOfflineSaving(true);
    try {
      const globalRes = await updateConfigs({
        device_offline_grace_enabled: graceEnabled ? 'true' : 'false',
        device_offline_grace_seconds: graceSeconds || '20',
        device_offline_retain_enabled: retainEnabled ? 'true' : 'false',
        device_offline_retain_seconds: retainSeconds || '86400'
      });
      if (globalRes.code !== 0) {
        showApiFailure(tr("保存"), globalRes);
        return;
      }

      const groupPayload = groups.map(g => {
        const o = groupOverrides[g.id] || { graceEnabled: false, graceSeconds: '', retainEnabled: false, retainSeconds: '' };
        return {
          id: g.id,
          offlineGraceEnabled: o.graceEnabled,
          offlineGraceSeconds: o.graceSeconds ? parseInt(o.graceSeconds) : null,
          offlineRetainEnabled: o.retainEnabled,
          offlineRetainSeconds: o.retainSeconds ? parseInt(o.retainSeconds) : null
        };
      });
      const groupRes = await updateDeviceGroupOfflineConfig(groupPayload);
      if (groupRes.code === 0) {
        toast.success(tr("离线通知配置已保存"));
        loadAll();
      } else {
        showApiFailure(tr("保存"), groupRes);
      }
    } catch (error) {
      showApiFailure(tr("保存"), { msg: tr("请求出错，请重试") });
    } finally {
      setOfflineSaving(false);
    }
  };

  const isChanged = (key: SnapshotKey, current: string) =>
    savedSnapshots[key] !== undefined && savedSnapshots[key] !== current;
  const telegramChanged = isChanged('telegram', telegramSnapshot(telegramEnabled, telegramToken, telegramWebhookUrl));
  const offlineChanged = isChanged('offlineGlobal', offlineGlobalSnapshot(graceEnabled, graceSeconds, retainEnabled, retainSeconds))
    || isChanged('offlineGroups', offlineGroupsSnapshot(groupOverrides));
  const templatesChanged = isChanged('templates', currentTemplatesSnapshot);

  if (loading) return null;

  return (
    <div className="settings-page push-settings p-4 lg:p-6 space-y-3.5">
      {/* Telegram Bot 推送通道 */}
      <Card className="settings-panel">
        <CardHeader className="flex flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <div className="flex items-center gap-1.5">
            <h1 className="text-base font-semibold text-foreground">
              <HelpTooltip content={tr("用于向用户 / 管理员发送充值到账、设备上下线等推送通知，采用长轮询方式接收 Telegram 消息，无需公网 HTTPS 入口")}>{tr("Telegram Bot 推送通道")}</HelpTooltip>
            </h1>
          </div>
        </CardHeader>
        <CardBody className="p-4 lg:p-6 space-y-3.5">
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 lg:gap-x-0 items-center">
            <label id="telegramEnabledLabel" htmlFor="telegramEnabled" className="text-sm font-medium text-foreground">{tr("启用 Telegram Bot")}</label>
            <div className="flex items-center w-full lg:pl-7"><Switch classNames={SWITCH_CLASSES} ref={switchInputRef("telegramEnabled")} aria-labelledby="telegramEnabledLabel" size="sm" isSelected={telegramEnabled} onValueChange={setTelegramEnabled} /></div>
          </div>
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 lg:gap-x-0 items-start">
            <label htmlFor="telegramToken" className="text-sm font-medium text-foreground pt-2">{tr("机器人令牌")}</label>
            <Input id="telegramToken" isDisabled={!telegramEnabled} size="sm" autoComplete="off" placeholder={tr("请输入 Bot 的 Token")} value={telegramToken} onChange={(e) => setTelegramToken(e.target.value)} variant="bordered" className="w-full data-[disabled=true]:opacity-100" />
          </div>
          {(telegramEnabled || telegramUsername) && (
            <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 lg:gap-x-0 items-start">
              <label htmlFor="telegramUsername" className="text-sm font-medium text-foreground pt-2 inline-flex items-center gap-1 leading-none">
                <HelpTooltip content={tr("保存 Bot Token 后自动校验并回填，用于生成绑定跳转链接，无需手动填写")}>{tr("Bot 用户名")}</HelpTooltip>
              </label>
              <Input id="telegramUsername" size="sm" autoComplete="off" isReadOnly placeholder={tr("保存 Bot Token 后自动填充")} value={telegramUsername} variant="bordered" className="w-full" />
            </div>
          )}
          <div>
            <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 lg:gap-x-0 items-start">
              <label htmlFor="telegramWebhookUrl" className="text-sm font-medium text-foreground pt-2 inline-flex items-center gap-1 leading-none">
                <HelpTooltip content={tr("可选。不填则使用长轮询（Poller）模式拉取消息；填写后 Telegram 会改为主动推送到此地址，保存时自动向 Telegram 注册/取消注册")}>{tr("Webhook 地址")}</HelpTooltip>
              </label>
              <Input id="telegramWebhookUrl" isDisabled={!telegramEnabled}
                classNames={{ inputWrapper: 'pr-0 overflow-hidden' }}
                size="sm"
                autoComplete="off"
                placeholder={telegramEnabled ? tr("留空则使用 Poller 模式") : ""}
                value={telegramWebhookUrl}
                onChange={(e) => setTelegramWebhookUrl(e.target.value)}
                variant="bordered"
                className="w-full data-[disabled=true]:opacity-100"
                endContent={
                  <button
                    type="button"
                    className="h-8 w-[100px] shrink-0 border-l border-default-300 text-sm font-medium text-default-600 hover:text-foreground disabled:text-default-300 disabled:cursor-not-allowed"
                    disabled={!telegramEnabled || !telegramToken}
                    onClick={() => setTelegramWebhookUrl(`${window.location.origin}/api/v1/telegram/webhook/${telegramToken}`)}
                  >
                    {tr("自动填充")}
                  </button>
                }
              />
            </div>
            <Collapse isOpen={telegramEnabled && Boolean(telegramToken)} contentClassName="pt-4">
              <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 lg:gap-x-0 items-center pt-3 border-t border-default-100">
                <div>
                  <p className="text-sm font-medium text-foreground">{tr("发送测试消息")}</p>
                  <p className="mt-1 text-xs text-default-500 max-w-md">{tr("向当前管理员账号已绑定的 Telegram 发送一条测试消息（需先在个人中心绑定 Telegram）")}</p>
                </div>
                <div className="w-full">
                  <Button size="sm" className={ACTION_BUTTON} variant="bordered" isLoading={telegramTesting} onPress={handleTestTelegram}>{tr("发送测试消息")}</Button>
                </div>
              </div>
            </Collapse>
          </div>
          <div className="flex justify-end">
            <Button size="sm" className={ACTION_BUTTON} color="primary" isDisabled={!telegramChanged && !(telegramEnabled && telegramToken)} onPress={saveTelegramChannel} isLoading={telegramSaving}>
              {telegramChanged || !telegramEnabled || !telegramToken ? tr("保存通道配置") : tr("重新同步通道配置")}
            </Button>
          </div>
        </CardBody>
      </Card>

      {/* 设备离线通知 */}
      <Card className="settings-panel">
        <CardHeader className="flex flex-row items-center gap-1.5 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">
            <HelpTooltip content={tr("控制设备断线后多久才判定离线、离线后最后一次状态信息保留多久")}>{tr("设备离线通知")}</HelpTooltip>
          </h1>
        </CardHeader>
        <CardBody className="p-4 lg:p-6 space-y-3.5">
          <div className="flex gap-3 p-4 sm:px-6 sm:py-5 rounded-lg border border-primary-200 bg-primary-50 dark:bg-[#111b2c] dark:border-[#15325b] text-sm leading-[26px]">
            <InfoIcon />
            <div>
              <p className="mb-1 text-base font-semibold">{tr("行为说明")}</p>
              <p>{tr("1. 设备离线宽限期：从最后一次心跳开始计时，启用时最短为 3 秒。超过后会标记离线并触发通知。")}</p>
              <p>{tr("2. 设备离线保留期：设备离线后继续保留在线会话信息的最长时间，超过后会被彻底移除。")}</p>
              <p>{tr("3. 全局默认值可以单独开启或关闭；关闭时，宽限期为断线立即标记离线，保留期为不保留离线前的状态。")}</p>
              <p>{tr("4. 若某个设备组未启用自定义值，则自动继承全局默认值；若全局默认也未启用，则按第 3 条处理。")}</p>
            </div>
          </div>

          <section className="rounded-lg border border-default-200">
            <h2 className="border-b border-default-200 px-3 py-2 text-sm font-semibold text-foreground">{tr("全局默认设置")}</h2>
            <div className="grid grid-cols-1 items-center gap-x-14 gap-y-3 p-3 md:grid-cols-2">
              <label id="graceEnabledLabel" htmlFor="graceEnabled" className="text-sm font-semibold text-foreground">
                <HelpTooltip content={tr("设备最后一次心跳超过该时间后才标记为离线")}>{tr("设备离线宽限期")}</HelpTooltip>
              </label>
              <OfflineDuration id="graceEnabled" label={tr("设备离线宽限期")} enabled={graceEnabled} seconds={graceSeconds}
                min={3} onToggle={setGraceEnabled} onSecondsChange={setGraceSeconds} />
              <label id="retainEnabledLabel" htmlFor="retainEnabled" className="text-sm font-semibold text-foreground">
                <HelpTooltip content={tr("设备离线后，最后一次状态信息继续保留展示的时长")}>{tr("设备离线保留期")}</HelpTooltip>
              </label>
              <OfflineDuration id="retainEnabled" label={tr("设备离线保留期")} enabled={retainEnabled} seconds={retainSeconds}
                onToggle={setRetainEnabled} onSecondsChange={setRetainSeconds} />
            </div>
          </section>

          <section className="min-w-0 rounded-lg border border-default-200">
            <h2 className="border-b border-default-200 px-3 py-2 text-sm font-semibold text-foreground">{tr("设备组覆盖设置")}</h2>
            <div className="management-page p-3">
              <div className="settings-table-scroll">
                <Table removeWrapper aria-label={tr("设备组离线通知覆盖设置")} classNames={{ ...HEADER_TABLE_CLASS_NAMES, table: "min-w-[640px] w-full table-fixed" }}>
                  <TableHeader>
                    <TableColumn className={`${HEADER_COLUMN_CLASS} w-[16.4%]`}>{tr("设备组")}</TableColumn>
                    <TableColumn className={HEADER_COLUMN_CLASS}>{tr("自定义设备离线宽限期")}</TableColumn>
                    <TableColumn className={HEADER_COLUMN_CLASS}>{tr("自定义设备离线保留期")}</TableColumn>
                  </TableHeader>
                  <TableBody emptyContent={<EmptyState />}>
                    {groups.map(group => {
                      const o = groupOverrides[group.id] || { graceEnabled: false, graceSeconds: '', retainEnabled: false, retainSeconds: '' };
                      return (
                        <TableRow key={group.id}>
                          <TableCell className="font-medium">{group.name} (#{group.id})</TableCell>
                          <TableCell>
                            <OfflineDuration label={tr("{0} 自定义设备离线宽限期", group.name)} min={3}
                              enabled={o.graceEnabled} seconds={o.graceSeconds}
                              onToggle={v => updateGroupOverride(group.id, { graceEnabled: v })}
                              onSecondsChange={v => updateGroupOverride(group.id, { graceSeconds: v })} />
                          </TableCell>
                          <TableCell>
                            <OfflineDuration label={tr("{0} 自定义设备离线保留期", group.name)}
                              enabled={o.retainEnabled} seconds={o.retainSeconds}
                              onToggle={v => updateGroupOverride(group.id, { retainEnabled: v })}
                              onSecondsChange={v => updateGroupOverride(group.id, { retainSeconds: v })} />
                          </TableCell>
                        </TableRow>
                      );
                    })}
                  </TableBody>
                </Table>
              </div>
            </div>
          </section>

          <div className="flex justify-end">
            <Button size="sm" className={ACTION_BUTTON} color="primary" isDisabled={!offlineChanged} onPress={saveOfflineConfig} isLoading={offlineSaving}>{tr("保存离线通知配置")}</Button>
          </div>
        </CardBody>
      </Card>

      {/* Telegram 消息模板与提醒设置 */}
      <Card className="settings-panel">
        <CardHeader className="flex flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <div className="flex items-center gap-1.5">
            <h1 className="text-base font-semibold text-foreground">
              <HelpTooltip content={tr("自定义各类 Telegram 通知的正文内容，以及到期/流量提醒的阈值与每日推送时间；标题由系统固定生成，Telegram 关联多个账号时还会自动加上账号名")}>{tr("消息模板与提醒设置")}</HelpTooltip>
            </h1>
          </div>
          <Button size="sm" className={ACTION_BUTTON} color={templatesChanged ? 'primary' : 'default'} isDisabled={!templatesChanged} onPress={saveTemplates} isLoading={templatesSaving}>{tr("保存模板与设置")}</Button>
        </CardHeader>
        <CardBody className="p-4 lg:p-6 space-y-3.5">
          <div>
            <label htmlFor="notificationLanguage" className="text-sm font-medium">{tr("全站 Telegram 通知语言")}</label>
            <select id="notificationLanguage" className="block mt-1 rounded-lg border border-default-200 bg-content1 px-3 py-2 text-sm"
              value={notificationLanguage} onChange={event => {
                const value = event.target.value;
                if (isLanguage(value)) setNotificationLanguage(value);
              }}>
              {Object.entries(languages).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
            </select>
            <p className="mt-1 text-xs text-default-500">{tr("自定义模板会保留原文。留空或恢复默认后，将使用所选语言。")}</p>
          </div>
          <div className="grid grid-cols-3 gap-3">
            <div>
              <label htmlFor="expiryReminderDays" className="text-xs font-medium text-foreground mb-1 block">{tr("到期提醒阈值（天）")}</label>
              <Input id="expiryReminderDays" autoComplete="off" type="number" size="sm" variant="bordered" value={expiryReminderDays} onChange={(e) => setExpiryReminderDays(e.target.value)} />
            </div>
            <div>
              <label htmlFor="flowReminderPercent" className="text-xs font-medium text-foreground mb-1 block">{tr("流量提醒阈值（%）")}</label>
              <Input id="flowReminderPercent" autoComplete="off" type="number" size="sm" variant="bordered" value={flowReminderPercent} onChange={(e) => setFlowReminderPercent(e.target.value)} />
            </div>
            <div>
              <label htmlFor="reminderHour" className="text-xs font-medium text-foreground mb-1 block inline-flex items-center gap-1">
                <HelpTooltip content={tr("0-23 的整数，例如 9 表示每天 9:00 左右检查并推送到期/流量提醒")}>{tr("每日推送时间（小时）")}</HelpTooltip>
              </label>
              <Input id="reminderHour" autoComplete="off" type="number" size="sm" variant="bordered" value={reminderHour} onChange={(e) => setReminderHour(e.target.value)} />
            </div>
          </div>

          <div className="space-y-4 pt-2 border-t border-default-100">
            {TEMPLATE_META.map((meta) => (
              <div key={meta.key} className="space-y-1">
                <div className="flex items-center justify-between">
                  <HelpTooltip content={[tr("可用占位符：{0}", meta.placeholders), meta.note].filter(Boolean).join('\n')}>
                    <label htmlFor={meta.key} className="text-sm font-medium text-foreground">{meta.title}</label>
                  </HelpTooltip>
                  <button
                    type="button"
                    className="push-template-reset text-xs font-medium text-default-500 hover:text-foreground"
                    onClick={() => resetTemplate(meta.key)}
                  >
                    {tr("恢复默认")}
                  </button>
                </div>
                <Textarea id={meta.key}
                  autoComplete="off"
                  size="sm"
                  variant="bordered"
                  minRows={2}
                  placeholder={translateIn(notificationLanguage, meta.defaultValue)}
                  value={templates[meta.key] ?? ''}
                  onChange={(e) => setTemplates(prev => ({ ...prev, [meta.key]: e.target.value }))}
                />
              </div>
            ))}
          </div>
        </CardBody>
      </Card>
    </div>
  );
}
