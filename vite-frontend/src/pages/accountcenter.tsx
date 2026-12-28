import { tr } from "../i18n/index.ts";
import { getToken } from '@/utils/auth';
import { getUserIdFromToken } from '@/utils/jwt';
import { CheckOutlined, CopyOutlined, DisconnectOutlined, DownOutlined, LinkOutlined, LockOutlined, PlusCircleOutlined, RightOutlined, SearchOutlined, SettingOutlined, SyncOutlined, UserOutlined } from "@/components/ant-icons";
import { useState, useEffect, useRef, useCallback, ReactNode } from 'react';
import { canAccessPath, useMenuPermissions } from '@/utils/menu-permissions';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Modal, ModalContent, ModalHeader, NoticeHeader, ModalBody, ModalFooter, useDisclosure } from "@/components/draggable-modal";
import { Input } from "@heroui/input";
import { Popconfirm } from "@/components/popconfirm";
import { AnimatePresence, motion, useReducedMotion } from 'framer-motion';
import toast from 'react-hot-toast';

import { menuVariants } from '@/components/menu-motion';
import { Collapse } from '@/components/collapse';
import { EmptyState } from '@/components/empty-state';
import { showInfoDialog } from '@/components/error-dialog';
import { HelpTooltip } from '@/components/help-tooltip';
import { formatWalletOrderReceipt, type WalletOrderReceipt } from '@/api/wallet-requests';
import { UNLIMITED_QUOTA } from '@/utils/package-type';
import { copyText } from '@/utils/clipboard';
import { safeLogout } from '@/utils/logout';
import { isTimeConfigured, formatExpiryTime } from '@/utils/time';
import {
  getUserPackageInfo,
  updateAutoRenew,
  purchasePackage,
  getPackagePlanList,
  getDeviceGroupList,
  resetPassword,
  updateNotifySettings,
  getTelegramBindCode,
  unbindTelegram,
  getSubscriptionToken,
  resetSubscriptionToken,
} from '@/api';

interface UserInfo {
  user: string;
  groupId: number | null;
  groupName: string | null;
  packageId: number | null;
  packageName: string | null;
  expTime: number | null;
  renewalState: string;
  renewalPrice?: number | null;
  flow: number;
  inFlow: number;
  outFlow: number;
  num: number;
  walletBalance: number;
  autoRenew: number;
  telegramBound: boolean;
  notifyPaymentMode: number;
  notifyDeviceMode: number;
  notifyDeviceGroupIds: number[];
  notifyRenewMode: number;
  notifyExpiryMode: number;
  notifyFlowMode: number;
}

interface PackagePlanItem {
  id: number;
  name: string;
  price: number;
}

interface DeviceGroupOption {
  id: number;
  name: string;
}

const GB = 1024 * 1024 * 1024;

// 这个页面的按钮和输入框用细边框，和用户信息的文字同样大小
const OUTLINE_BUTTON = 'h-8 rounded-md px-[15px] border-1 border-default-300 dark:border-[#424242] text-sm font-normal';
const DANGER_OUTLINE_BUTTON = 'h-8 rounded-md px-[15px] border-1 !border-red-500 !text-red-500 text-sm font-normal';
const THIN_INPUT = { inputWrapper: 'border-1' };

const LockIcon = () => (
  <LockOutlined className="w-4 h-4 text-default-400 flex-shrink-0" />
);

const UserFieldIcon = () => (
  <UserOutlined className="w-4 h-4 text-default-400 flex-shrink-0" />
);

const RenewIcon = () => <SyncOutlined />;
const RechargeIcon = () => <PlusCircleOutlined />;
const LinkIcon = () => <LinkOutlined />;
const UnlinkIcon = () => <DisconnectOutlined />;
const SettingsIcon = () => <SettingOutlined />;

const ModePicker = ({
  value,
  options,
  onChange,
}: {
  value: number;
  options: { value: number; label: string }[];
  onChange: (value: number) => void;
}) => (
  <div role="radiogroup" className="flex w-full sm:w-fit overflow-hidden rounded-md border border-default-300 dark:border-[#424242]">
    {options.map((opt, index) => (
      <button
        key={opt.value}
        type="button"
        role="radio"
        aria-checked={value === opt.value}
        onClick={() => onChange(opt.value)}
        className={`push-mode h-[30px] min-w-0 flex-1 sm:flex-none px-0 sm:px-[15px] whitespace-nowrap text-sm transition-colors outline-none focus-visible:underline ${index > 0 ? 'border-l border-default-300 dark:border-[#424242]' : ''} ${value === opt.value ? 'bg-primary dark:bg-[#1668dc] text-white' : 'text-foreground hover:text-primary dark:hover:text-[#1677ff]'}`}
      >
        {opt.label}
      </button>
    ))}
  </div>
);

const RECEIVE_OPTIONS = [{ value: 0, label: tr("不接收") }, { value: 1, label: tr("接收") }];

/** 推送设置里的一种通知：标题 + 模式等配置行 */
const NotifyCard = ({ title, children }: { title: ReactNode; children: ReactNode }) => (
  <div className="rounded-lg border border-default-200 dark:border-[#303030]">
    <div className="flex min-h-[38px] items-center px-3 border-b border-default-200 dark:border-[#303030] text-sm font-semibold text-foreground">{title}</div>
    <div className="px-3 pt-[11px] pb-3 space-y-2.5">{children}</div>
  </div>
);

const NotifyRow = ({ label, children }: { label: string; children: ReactNode }) => (
  <div className="flex items-center gap-2 sm:gap-4 max-[360px]:flex-col max-[360px]:items-stretch">
    <span className="w-8 sm:w-14 flex-shrink-0 text-sm text-foreground">{label}</span>
    <div className="flex-1 min-w-0 max-[360px]:flex-auto">{children}</div>
  </div>
);

/** 可搜索的多选框：聚焦时搜索并勾选，失去焦点后显示已选的名称 */
const GroupMultiSelect = ({
  placeholder,
  options,
  selected,
  onToggle,
}: {
  placeholder: string;
  options: DeviceGroupOption[];
  selected: number[];
  onToggle: (id: number) => void;
}) => {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const containerRef = useRef<HTMLDivElement>(null);
  const reduceMotion = useReducedMotion();

  useEffect(() => {
    if (!open) return;
    const handlePointerDown = (event: PointerEvent) => {
      if (!containerRef.current?.contains(event.target as globalThis.Node)) {
        setOpen(false);
        setQuery('');
      }
    };
    document.addEventListener('pointerdown', handlePointerDown);
    return () => document.removeEventListener('pointerdown', handlePointerDown);
  }, [open]);

  const keyword = query.trim().toLowerCase();
  const filtered = options.filter((group) => group.name.toLowerCase().includes(keyword));
  const selectedNames = options.filter((group) => selected.includes(group.id)).map((group) => group.name).join(tr("，"));

  return (
    <div ref={containerRef} className="relative">
      <Input
        autoComplete="off"
        size="sm"
        variant="bordered"
        aria-label={placeholder}
        classNames={{ inputWrapper: 'border-1' }}
        placeholder={placeholder}
        value={open ? query : selectedNames}
        onFocus={() => setOpen(true)}
        onChange={(event) => setQuery(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && open) {
            event.stopPropagation();
            setOpen(false);
            setQuery('');
          }
        }}
        endContent={
          open ? <SearchOutlined className="w-4 h-4 text-default-400 flex-shrink-0" /> : <DownOutlined className="w-4 h-4 text-default-400 flex-shrink-0" />
        }
      />
      <AnimatePresence>
        {open && (
          <motion.div
            initial={reduceMotion ? false : "initial"}
            animate="enter"
            exit={reduceMotion ? { opacity: 0, transition: { duration: 0 } } : "exit"}
            variants={menuVariants}
            className="absolute z-50 left-0 right-0 mt-1 max-h-48 overflow-y-auto rounded-medium border-1 border-default-200 bg-content1 shadow-medium p-1"
          >
            {filtered.length === 0 ? (
              <EmptyState compact className="py-3" />
            ) : (
              filtered.map((group) => (
                <button
                  key={group.id}
                  type="button"
                  onClick={() => onToggle(group.id)}
                  className={`flex w-full items-center justify-between rounded-small px-2.5 py-1.5 text-left text-sm hover:bg-default-100 ${selected.includes(group.id) ? 'text-primary' : 'text-foreground'}`}
                >
                  <span className="truncate">{group.name}</span>
                  {selected.includes(group.id) && (
                    <CheckOutlined className="w-4 h-4 flex-shrink-0" />
                  )}
                </button>
              ))
            )}
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
};

function readSubscriptionVersion(key: string) {
  try { return localStorage.getItem(key); } catch { return null; }
}

function publishSubscriptionVersion(key: string) {
  try {
    localStorage.setItem(key, crypto.getRandomValues(new Uint32Array(4)).join('-'));
  } catch {
    // 配额不足时仍可删除旧版本。无版本时复制操作直接向服务端取地址。
    try { localStorage.removeItem(key); } catch { /* 存储不可用 */ }
  }
}

export default function AccountCenterPage() {
  const [session] = useState(getToken);
  const navigate = useNavigate();
  const { loaded, permissions } = useMenuPermissions();
  const [loading, setLoading] = useState(true);
  const [isAdminUser, setIsAdminUser] = useState(() => {
    const stored = localStorage.getItem('admin');
    return stored === null ? parseInt(localStorage.getItem('role_id') || '1', 10) === 0 : stored === 'true';
  });
  const [userInfo, setUserInfo] = useState<UserInfo | null>(null);
  const [repeatRenewal, setRepeatRenewal] = useState<{
    packageId: number;
    renewalState: string;
    receipt: WalletOrderReceipt;
  } | null>(null);
  const [plans, setPlans] = useState<PackagePlanItem[]>([]);
  const [deviceGroups, setDeviceGroups] = useState<DeviceGroupOption[]>([]);

  const [autoRenewLoading, setAutoRenewLoading] = useState(false);
  const [renewLoading, setRenewLoading] = useState(false);
  const [confirmation, setConfirmation] = useState<'telegram' | 'renew' | 'renewDetails' | 'autoRenew' | 'resetSubscription' | null>(null);

  // 重置密码
  const [newUsername, setNewUsername] = useState('');
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [resetLoading, setResetLoading] = useState(false);
  const { isOpen: isGeneratedOpen, onOpenChange: onGeneratedOpenChange } = useDisclosure();
  const [generatedPassword, setGeneratedPassword] = useState('');

  // Telegram 绑定
  const { isOpen: isBindOpen, onOpen: openBind, onClose: closeBind } = useDisclosure();
  const [bindCode, setBindCode] = useState('');
  const [botUsername, setBotUsername] = useState('');
  const [bindLoading, setBindLoading] = useState(false);
  const [unbindLoading, setUnbindLoading] = useState(false);

  // 推送设置
  const { isOpen: isPushOpen, onOpen: openPush, onOpenChange: onPushOpenChange } = useDisclosure();
  const [paymentMode, setPaymentMode] = useState(0);
  const [deviceMode, setDeviceMode] = useState(0);
  const [selectedGroupIds, setSelectedGroupIds] = useState<number[]>([]);
  const [renewMode, setRenewMode] = useState(1);
  const [expiryMode, setExpiryMode] = useState(1);
  const [flowMode, setFlowMode] = useState(1);
  const [pushSaving, setPushSaving] = useState(false);
  const [pushChannelOpen, setPushChannelOpen] = useState(false);

  // 订阅流量 Token：页面打开时就取好（没有时后端生成），点击复制时直接用。
  // HTTP 站点降级用的 execCommand 复制要求紧跟用户操作，点击后再等一次接口返回会静默失败
  const subscriptionKey = `subscription-revision:${session && getUserIdFromToken(session)}`;
  const subscriptionCache = useRef<{ token: string; version: string | null }>();
  const [subTokenResetting, setSubTokenResetting] = useState(false);
  const subscriptionRevision = useRef(0);

  const readSubscription = useCallback(async () => {
    const revision = subscriptionRevision.current;
    const version = readSubscriptionVersion(subscriptionKey);
    const res = await getSubscriptionToken(session);
    if (revision !== subscriptionRevision.current || getToken() !== session ||
        version !== readSubscriptionVersion(subscriptionKey)) return;
    if (res.code !== 0 || !res.data?.token) throw new Error(tr(res.msg || "获取订阅地址失败"));
    subscriptionCache.current = { token: res.data.token, version };
    return res.data.token as string;
  }, [session, subscriptionKey]);

  useEffect(() => {
    const preload = () => { void readSubscription().catch(() => {}); };
    const onStorage = (event: StorageEvent) => {
      if (event.key !== null && event.key !== subscriptionKey) return;
      subscriptionRevision.current++;
      subscriptionCache.current = undefined;
      preload();
    };
    window.addEventListener('storage', onStorage);
    if (readSubscriptionVersion(subscriptionKey) === null) publishSubscriptionVersion(subscriptionKey);
    preload();
    return () => {
      window.removeEventListener('storage', onStorage);
      subscriptionRevision.current++;
    };
  }, [readSubscription, subscriptionKey]);
  // 白名单 / 黑名单切到其它模式时，设备组一行收起过程中仍显示原来的名称，不跟着变
  const lastListModeRef = useRef(1);
  if (deviceMode === 1 || deviceMode === 2) lastListModeRef.current = deviceMode;

  useEffect(() => {
    let adminFlag = localStorage.getItem('admin') === 'true';
    if (localStorage.getItem('admin') === null) {
      const roleId = parseInt(localStorage.getItem('role_id') || '1', 10);
      adminFlag = roleId === 0;
      localStorage.setItem('admin', adminFlag.toString());
    }
    setIsAdminUser(adminFlag);
    loadData();
  }, []);

  const hasUserInfo = Boolean(userInfo);
  useEffect(() => {
    if (!hasUserInfo) return;
    const toastId = toast.success(tr("刷新用户信息成功"));
    return () => toast.dismiss(toastId);
  }, [hasUserInfo]);

  const loadData = async () => {
    setLoading(true);
    try {
      const [userRes, plansRes, groupsRes] = await Promise.all([
        getUserPackageInfo(),
        getPackagePlanList(),
        getDeviceGroupList(),
      ]);

      if (userRes.code === 0 && userRes.data?.userInfo) {
        const info = userRes.data.userInfo;
        setUserInfo(info);
        setPaymentMode(info.notifyPaymentMode ?? 0);
        setDeviceMode(info.notifyDeviceMode ?? 0);
        setSelectedGroupIds(info.notifyDeviceGroupIds ?? []);
        setRenewMode(info.notifyRenewMode ?? 1);
        setExpiryMode(info.notifyExpiryMode ?? 1);
        setFlowMode(info.notifyFlowMode ?? 1);
      } else {
        toast.error(tr(userRes.msg || "获取用户信息失败"));
      }

      if (plansRes.code === 0) {
        setPlans(plansRes.data || []);
      }

      if (groupsRes.code === 0) {
        setDeviceGroups((groupsRes.data || []).map((g: any) => ({ id: g.id, name: g.name })));
      }
    } catch (error) {
      toast.error(tr("加载个人信息失败"));
    } finally {
      setLoading(false);
    }
  };

  const currentPlan = userInfo?.packageId && userInfo.renewalPrice != null
    ? { id: userInfo.packageId, name: userInfo.packageName || `#${userInfo.packageId}`, price: userInfo.renewalPrice }
    : plans.find(plan => plan.id === userInfo?.packageId);

  const handleAutoRenewChange = async (checked: boolean) => {
    setAutoRenewLoading(true);
    try {
      const res = await updateAutoRenew(checked);
      if (res.code === 0) {
        setUserInfo((prev) => (prev ? { ...prev, autoRenew: checked ? 1 : 0 } : prev));
        toast.success(tr("保存成功"), { id: 'auto-renew-saved' });
      } else {
        toast.error(tr(res.msg || "设置失败"));
      }
    } catch {
      toast.error(tr("设置失败"));
    } finally {
      setAutoRenewLoading(false);
    }
  };

  const handleRenew = async (confirmed?: NonNullable<typeof repeatRenewal>) => {
    const packageId = confirmed?.packageId ?? userInfo?.packageId;
    const renewalState = confirmed?.renewalState ?? userInfo?.renewalState;
    if (!packageId || renewLoading) return;
    if (!renewalState) {
      toast.error(tr("未能取得当前套餐周期，请刷新后确认"));
      return;
    }
    setRenewLoading(true);
    try {
      const res = await purchasePackage(packageId, undefined, renewalState, confirmed?.receipt.previousOrderNo, session);
      if (res.code === 409 && res.data?.previousOrderNo) {
        setRepeatRenewal({ packageId, renewalState, receipt: res.data });
        return;
      } else if (res.code === 0 && res.data?.pending) {
        toast(tr(res.msg || "订单处理中，请稍后查看"));
        loadData();
      } else if (res.code === 0) {
        toast.success(tr("续费成功"));
        loadData();
      } else {
        toast.error(tr(res.msg || "续费失败"));
        if (res.code === 409) loadData();
      }
      setRepeatRenewal(null);
      setConfirmation(null);
    } catch {
      toast.error(tr("续费失败"));
    } finally {
      setRenewLoading(false);
    }
  };

  const handleResetPassword = async () => {
    if (newUsername.trim() && newUsername.trim().length < 3) {
      toast.error(tr("用户名长度至少3位"));
      return;
    }
    if (!currentPassword) {
      toast.error(tr("请输入当前密码"));
      return;
    }
    if (newPassword && newPassword.length < 5) {
      toast.error(tr("新密码长度不能少于5位"));
      return;
    }
    if (newPassword && newPassword !== confirmPassword) {
      toast.error(tr("两次输入的新密码不一致"));
      return;
    }

    setResetLoading(true);
    try {
      const res = await resetPassword(currentPassword, newPassword || undefined, newUsername.trim() || undefined, session);
      if (getToken() !== session) return;
      if (res.code === 0) {
        setNewUsername('');
        setCurrentPassword('');
        setNewPassword('');
        setConfirmPassword('');
        if (res.data?.generatedPassword) {
          setGeneratedPassword(res.data.generatedPassword);
          onGeneratedOpenChange();
        } else {
          toast.success(tr("密码重置成功，请使用新密码重新登录"));
          safeLogout();
          navigate('/', { replace: true });
        }
      } else {
        toast.error(tr(res.msg || "重置失败"));
      }
    } catch {
      toast.error(tr("重置失败"));
    } finally {
      setResetLoading(false);
    }
  };

  // 订阅流量查询地址（openApi/subStore）：用账号专属的 Token，地址里不含账号密码。
  // 将面板 API 地址转成可在其他客户端使用的完整地址。
  // format=json 时返回 {"upload","download","total","expire"}，响应头 subscription-userinfo 照常带上
  const subscriptionUrl = (token: string) => {
    const base = new URL(axios.defaults.baseURL || '/api/v1/', window.location.href).toString().replace(/\/?$/, '/');
    return `${base}openApi/subStore?token=${token}&format=json`;
  };

  const handleCopySubscriptionUrl = async () => {
    if (subTokenResetting || getToken() !== session) return;
    const cached = subscriptionCache.current;
    const version = readSubscriptionVersion(subscriptionKey);
    let token = version !== null && cached?.version === version ? cached.token : undefined;
    if (!token) {
      try {
        token = await readSubscription();
      } catch {
        toast.error(tr("获取订阅地址失败"));
        return;
      }
    }
    if (!token || getToken() !== session || subscriptionCache.current?.version !== readSubscriptionVersion(subscriptionKey)) return;
    const success = await copyText(subscriptionUrl(token));
    if (success) {
      toast.success(tr("已复制订阅流量地址"));
    } else {
      toast.error(tr("复制失败，请手动复制"));
    }
  };

  const handleResetSubscriptionToken = async () => {
    if (subTokenResetting || getToken() !== session) return;
    subscriptionRevision.current++;
    subscriptionCache.current = undefined;
    setSubTokenResetting(true);
    try {
      const res = await resetSubscriptionToken(session);
      // 通知其它分页重新读取服务端当前值，多个重置请求的响应可能乱序。
      publishSubscriptionVersion(subscriptionKey);
      subscriptionRevision.current++;
      subscriptionCache.current = undefined;
      if (getToken() !== session) return;
      if (res.code === 0 && res.data?.token) {
        toast.success(tr("已重置，请复制新地址"));
      } else {
        toast.error(tr(res.msg || "重置失败"));
      }
      await readSubscription().catch(() => {});
    } catch {
      toast.error(tr("重置失败"));
    } finally {
      setSubTokenResetting(false);
    }
  };

  const handleCopyGeneratedPassword = async () => {
    const success = await copyText(generatedPassword);
    if (success) {
      toast.success(tr("已复制"));
    } else {
      toast.error(tr("复制失败"));
    }
  };

  const handleGeneratedConfirm = () => {
    if (getToken() !== session) return;
    onGeneratedOpenChange();
    safeLogout();
    navigate('/', { replace: true });
  };

  const handleOpenBind = async () => {
    setBindLoading(true);
    try {
      const res = await getTelegramBindCode(session);
      if (getToken() !== session) return;
      if (res.code === 0) {
        setBindCode(res.data.code);
        setBotUsername(res.data.botUsername || '');
        openBind();
      } else if (res.code === 409) {
        showInfoDialog({ title: tr("绑定 Telegram"), message: tr(res.msg) });
      } else {
        toast.error(tr(res.msg || "获取绑定码失败"));
      }
    } catch {
      toast.error(tr("获取绑定码失败"));
    } finally {
      setBindLoading(false);
    }
  };

  const handleCloseBind = async () => {
    closeBind();
    try {
      const res = await getUserPackageInfo();
      if (getToken() !== session) return;
      if (res.code !== 0 || !res.data?.userInfo) {
        toast.error(tr(res.msg || "获取绑定状态失败"));
        return;
      }
      if (res.data.userInfo.telegramBound) {
        setUserInfo(prev => prev && { ...prev, telegramBound: true });
        toast.success(tr("绑定成功"));
      }
    } catch {
      if (getToken() === session) toast.error(tr("获取绑定状态失败"));
    }
  };

  const handleUnbind = async () => {
    setUnbindLoading(true);
    try {
      const res = await unbindTelegram(session);
      if (getToken() !== session) return;
      if (res.code === 0) {
        showInfoDialog({ title: tr("取消绑定 Telegram"), message: tr("已解除 Telegram 帐号关联") });
        loadData();
      } else {
        toast.error(tr(res.msg || "取消关联失败"));
      }
    } catch {
      toast.error(tr("取消关联失败"));
    } finally {
      setUnbindLoading(false);
    }
  };

  const toggleGroupSelected = (id: number) => {
    setSelectedGroupIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const handleSavePushSettings = async () => {
    setPushSaving(true);
    try {
      const res = await updateNotifySettings({
        paymentMode,
        deviceMode,
        deviceGroupIds: (deviceMode === 1 || deviceMode === 2) ? selectedGroupIds : [],
        renewMode,
        expiryMode,
        flowMode,
      });
      if (res.code === 0) {
        toast.success(tr("推送设置已保存"));
        onPushOpenChange();
        loadData();
      } else {
        toast.error(tr(res.msg || "保存失败"));
      }
    } catch {
      toast.error(tr("保存失败"));
    } finally {
      setPushSaving(false);
    }
  };

  if (!userInfo) {
    if (loading) return null;
    return (
      <div className="p-6 text-center text-default-500 text-sm">{tr("未获取到用户信息")}</div>
    );
  }

  const usedFlowGiB = (userInfo.inFlow + userInfo.outFlow) / GB;
  // 没有流量配额或已用完时用橙色提醒
  const unlimitedFlow = userInfo.flow === UNLIMITED_QUOTA;
  const flowWarning = !unlimitedFlow && (userInfo.flow <= 0 || usedFlowGiB >= userInfo.flow);
  // 套餐已过期、没配置到期时间（显示的 1970 年也是过去的时间）或流量用完时，套餐失效时间用橙色提醒
  const expiryWarning = !isTimeConfigured(userInfo.expTime) || userInfo.expTime < Date.now() || flowWarning;

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6 w-full space-y-3.5">
      <Card className="management-table-card">
        <CardHeader className="min-h-14 border-b border-default-200 px-6 py-4">
          <h2 className="text-base font-semibold text-foreground">{tr("用户信息")}</h2>
        </CardHeader>
        <CardBody className="p-6 gap-4">
          <Row label={tr("用户名")} value={userInfo.user} />
          <Row label={tr("用户类型")} value={isAdminUser ? tr("管理员") : tr("普通用户")} />
          <Row label={tr("用户组")} value={userInfo.groupName || (userInfo.groupId ? `#${userInfo.groupId}` : tr("未分组"))} />
          <Row label={tr("套餐")} value={userInfo.packageName || (userInfo.packageId ? `#${userInfo.packageId}` : tr("无"))} />
          {/* 没有配置到期时间（后端默认 0，或留空）时也显示这一行，显示 1970/1/1 上午8:00:00 */}
          <Row
            label={tr("套餐失效")}
            value={formatExpiryTime(userInfo.expTime)}
            valueClassName={expiryWarning ? 'text-orange-500' : undefined}
          />
          {currentPlan && (
            <Row
              label={tr("续费价格")}
              value={tr("{0} 元", currentPlan.price)}
              action={
                <Popconfirm title={tr("续费确认")} isOpen={confirmation === 'renew'}
                  onOpenChange={open => {
                    setConfirmation(current => open ? 'renew' : current === 'renew' ? null : current);
                    setRepeatRenewal(null);
                  }}
                  onConfirm={() => setConfirmation('renewDetails')}
                  trigger={<Button size="sm" variant="bordered" className={OUTLINE_BUTTON} startContent={<RenewIcon />}>{tr("立即续费")}</Button>}>
                  <p>{currentPlan.price > 0
                    ? tr("从余额支付 {0} 元续费「{1}」。", currentPlan.price, currentPlan.name)
                    : tr("确认免费续费「{0}」？", currentPlan.name)}</p>
                </Popconfirm>
              }
            />
          )}
          <Row label={tr("流量")} value={`${usedFlowGiB.toFixed(2)} GiB / ${userInfo.flow.toFixed(2)} GiB`} valueClassName={flowWarning ? 'text-orange-500' : undefined} />
          <Row label={tr("最大规则数")} value={String(userInfo.num)} />
          <Row
            label={tr("钱包余额")}
            value={tr("{0} 元", Number(userInfo.walletBalance ?? 0))}
            action={loaded && canAccessPath('/shop', permissions) && (
              <Button size="sm" variant="bordered" className={OUTLINE_BUTTON} startContent={<RechargeIcon />} onPress={() => navigate('/shop')}>
                {tr("充值")}
              </Button>
            )}
          />
          <Row
            label={tr("Telegram 关联")}
            value={userInfo.telegramBound ? tr("已绑定") : tr("未绑定")}
            action={
              <Popconfirm title={userInfo.telegramBound ? tr("取消关联 Telegram 帐号") : tr("关联 Telegram 帐号")}
                isOpen={confirmation === 'telegram'}
                onOpenChange={open => setConfirmation(open ? 'telegram' : null)}
                onConfirm={() => {
                  setConfirmation(null);
                  if (userInfo.telegramBound) void handleUnbind();
                  else void handleOpenBind();
                }}
                trigger={<Button size="sm" variant="bordered" className={userInfo.telegramBound ? DANGER_OUTLINE_BUTTON : OUTLINE_BUTTON}
                  startContent={userInfo.telegramBound ? <UnlinkIcon /> : <LinkIcon />} isLoading={unbindLoading || bindLoading}>
                  {userInfo.telegramBound ? tr("取消关联") : tr("关联")}
                </Button>} />
            }
          />
          <Row
            label={tr("推送信息")}
            value=""
            action={
              <Button size="sm" variant="bordered" className={OUTLINE_BUTTON} startContent={<SettingsIcon />} onPress={() => { setPushChannelOpen(false); openPush(); }}>
                {tr("设置")}
              </Button>
            }
          />
          <Row
            label={<HelpTooltip content={tr("请勿分享，泄露后可重置。")}>{tr("订阅流量")}</HelpTooltip>}
            value=""
            action={
              <>
                <Button size="sm" variant="bordered" className={OUTLINE_BUTTON} startContent={<CopyOutlined />} isDisabled={subTokenResetting} onPress={handleCopySubscriptionUrl}>
                  {tr("复制地址")}
                </Button>
                <Popconfirm title={tr("重置订阅地址")} isOpen={confirmation === 'resetSubscription'}
                  onOpenChange={open => setConfirmation(open ? 'resetSubscription' : null)}
                  loading={subTokenResetting}
                  onConfirm={() => {
                    setConfirmation(null);
                    void handleResetSubscriptionToken();
                  }}
                  trigger={<Button size="sm" variant="bordered" className={OUTLINE_BUTTON} startContent={<SyncOutlined />}
                    isLoading={subTokenResetting}>{tr("重置")}</Button>}>
                  {tr("重置后，原来的订阅地址会立即失效。")}
                </Popconfirm>
              </>
            }
          />
        </CardBody>
      </Card>

      {currentPlan && (
        <Modal isOpen={confirmation === 'renewDetails'} placement="center" hideCloseButton
          isDismissable={!renewLoading} isKeyboardDismissDisabled={renewLoading} scrollBehavior="inside"
          classNames={{ base: "notice-dialog", body: "notice-body", backdrop: "bg-black/50" }}
          onOpenChange={open => {
            if (!open && !renewLoading) {
              setConfirmation(null);
              setRepeatRenewal(null);
            }
          }}>
          <ModalContent>
            {onClose => (
              <>
                <NoticeHeader kind="confirm">{tr("立即续费")}</NoticeHeader>
                <ModalBody className="gap-3.5">
                  <p>{tr("当前套餐：")}{currentPlan.name}</p>
                  <p>{tr("当前失效时间：")}{formatExpiryTime(userInfo.expTime)}</p>
                  <p>{tr("余额支付：")}{currentPlan.price} {tr("元")}</p>
                  <h3 className="text-base font-semibold">{tr("提示")}</h3>
                  <p>{tr("续费将重新应用当前套餐的额度，并清零已用流量。")}</p>
                  <p>{tr("若当前套餐被隐藏，仍可续费。")}</p>
                  <p>{tr("若当前套餐被删除，则无法续费。")}</p>
                  <p>{tr("限时套餐从当前到期时间顺延；若已到期，则从续费时算起。")}</p>
                  {repeatRenewal && <p role="status">{formatWalletOrderReceipt(repeatRenewal.receipt)}</p>}
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" variant="bordered" className="dialog-btn" isDisabled={renewLoading} onPress={onClose}>{tr("取消")}</Button>
                  <Button size="sm" color="primary" className="dialog-btn" isLoading={renewLoading}
                    onPress={() => handleRenew(repeatRenewal ?? undefined)}>{repeatRenewal ? tr("再续一期") : tr("确定")}</Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>
      )}

      <Card className="management-table-card">
        <CardHeader className="min-h-14 border-b border-default-200 px-6 py-4">
          <h2 className="text-base font-semibold text-foreground">{tr("账户设置")}</h2>
        </CardHeader>
        <CardBody className="p-6 gap-10 sm:gap-14">
          <div className="flex flex-wrap items-center gap-x-3.5 gap-y-3">
            <div className="min-w-0">
              <p className="text-xl font-semibold text-foreground">{tr("自动续费")}</p>
              <p className="mt-3.5 pl-2.5 border-l-[3px] border-default-200 text-sm leading-[22px] text-default-600">{tr("如果您的套餐临近到期，或者流量用完，系统将自动续费。请保证余额充足，否则会续费失败。")}</p>
            </div>
            <Popconfirm title={userInfo.autoRenew === 1 ? tr("关闭自动续费") : tr("开启自动续费")}
              isOpen={confirmation === 'autoRenew'} onOpenChange={open => setConfirmation(open ? 'autoRenew' : null)}
              onConfirm={() => {
                setConfirmation(null);
                void handleAutoRenewChange(userInfo.autoRenew !== 1);
              }}
              trigger={<Button isIconOnly role="switch" aria-label={tr("自动续费")} aria-checked={userInfo.autoRenew === 1}
                isDisabled={autoRenewLoading} size="sm" radius="full"
                className={`h-[22px] w-11 min-w-11 justify-start px-0.5 ${userInfo.autoRenew === 1 ? 'bg-primary dark:bg-[#1668dc]' : 'bg-default-200 dark:bg-[#595959]'}`}>
                <span className={`size-[18px] rounded-full bg-white shadow-small motion-safe:transition-transform ${userInfo.autoRenew === 1 ? 'translate-x-[22px]' : ''}`} />
              </Button>}>
              {userInfo.autoRenew === 1 ? tr("关闭后，套餐需要手动续费。") : tr("套餐临近到期或流量用完时，将从钱包余额扣款续费。")}
            </Popconfirm>
          </div>

          <div className="space-y-6">
            <div>
              <p className="text-xl font-semibold text-foreground">{tr("重置密码")}</p>
              <p className="mt-3.5 pl-2.5 border-l-[3px] border-default-200 text-sm leading-[22px] text-default-600">{tr("如果您的密码已泄漏，可以在这里重置。用户名留空则不修改。重置操作会强制下线您在其他地方的登录。")}</p>
            </div>
            <div className="space-y-6 max-w-[530px]">
              <Input autoComplete="off" placeholder={tr("新用户名(选填)")} value={newUsername} onChange={(e) => setNewUsername(e.target.value)} variant="bordered" size="sm" classNames={THIN_INPUT} startContent={<UserFieldIcon />} />
              <Input autoComplete="off" type="password" placeholder={tr("当前密码")} value={currentPassword} onChange={(e) => setCurrentPassword(e.target.value)} variant="bordered" size="sm" classNames={THIN_INPUT} startContent={<LockIcon />} />
              <Input autoComplete="off" type="password" placeholder={tr("新密码，留空随机生成。")} value={newPassword} onChange={(e) => setNewPassword(e.target.value)} variant="bordered" size="sm" classNames={THIN_INPUT} startContent={<LockIcon />} />
              <Input autoComplete="off" type="password" placeholder={tr("确认新密码")} value={confirmPassword} onChange={(e) => setConfirmPassword(e.target.value)} variant="bordered" size="sm" classNames={THIN_INPUT} startContent={<LockIcon />} />
            </div>
            <Button size="sm" className="bg-[#c23c3c] text-white text-sm font-normal" isLoading={resetLoading} onPress={handleResetPassword}>{tr("重置密码")}</Button>
          </div>
        </CardBody>
      </Card>

      {/* Telegram 绑定码弹窗 */}
      <Modal isOpen={isBindOpen} onClose={handleCloseBind} classNames={{ base: "notice-dialog", body: "notice-body" }} scrollBehavior="inside" placement="center" backdrop="opaque">
        <ModalContent>
          <NoticeHeader kind="info">{tr("关联 Telegram")}</NoticeHeader>
          <ModalBody className="space-y-3 text-sm">
            <p className="text-default-600">
              {tr("请在 Telegram 中打开机器人")}{botUsername ? <b> @{botUsername}</b> : ''}{tr("，发送以下指令完成绑定：")}
            </p>
            <div className="px-3 py-2 rounded-medium bg-default-100 font-mono text-center text-base">/bind {bindCode}</div>
            {botUsername && (
              <Button
                as="a"
                href={`https://t.me/${botUsername}?start=${bindCode}`}
                target="_blank"
                rel="noopener noreferrer"
                color="default"
                variant="flat"
                className="w-full"
              >
                {tr("打开 Telegram")}
              </Button>
            )}
          </ModalBody>
          <ModalFooter>
            <Button size="sm" variant="bordered" className={OUTLINE_BUTTON} onPress={handleCloseBind}>{tr("关闭")}</Button>
          </ModalFooter>
        </ModalContent>
      </Modal>

      {/* 推送设置弹窗 */}
      <Modal isOpen={isPushOpen} onOpenChange={onPushOpenChange} placement="center" backdrop="opaque" hideCloseButton
        classNames={{ base: 'w-[calc(100%_-_2rem)] max-w-[600px] overflow-visible', backdrop: 'bg-black/50' }}>
        <ModalContent>
          <ModalHeader className="!px-4 sm:!px-6 !pb-2 leading-6">{tr("推送设置")}</ModalHeader>
          <ModalBody className="px-4 sm:px-6 py-0">
            <div className="rounded-lg border border-default-200 dark:border-[#424242]">
              <button
                type="button"
                aria-expanded={pushChannelOpen}
                onClick={() => setPushChannelOpen((open) => !open)}
                // 分隔线放在展开内容里跟着一起过渡；下圆角展开时立即去掉，收起时等高度收完再恢复
                className={`settings-disclosure-trigger flex w-full items-center min-h-[46px] gap-2.5 rounded-t-[7px] bg-default-100 dark:bg-[#2b2b2b] px-4 py-3 text-left text-sm text-foreground outline-none focus-visible:underline transition-[border-radius] duration-0 ${pushChannelOpen ? 'rounded-b-none' : 'rounded-b-[7px] delay-300'}`}
              >
                <RightOutlined className={`size-3.5 shrink-0 transition-transform duration-300 motion-reduce:transition-none ${pushChannelOpen ? 'rotate-90' : ''}`} />
                <span>{tr("通道: Telegram")}</span>
              </button>
              <Collapse isOpen={pushChannelOpen}>
                <div className="rounded-b-[7px] bg-background dark:bg-[#141414] p-3 sm:p-4 space-y-3.5 border-t border-default-200 dark:border-[#424242]">
                  {isAdminUser ? (
                    <>
                      <NotifyCard title={tr("收款信息")}>
                        <NotifyRow label={tr("模式")}>
                          <ModePicker value={paymentMode} options={RECEIVE_OPTIONS} onChange={setPaymentMode} />
                        </NotifyRow>
                      </NotifyCard>
                      <NotifyCard title={<HelpTooltip content={tr("接收全部设备组的通知；白名单只接收勾选的设备组；黑名单接收除勾选之外的所有设备组")}>{tr("设备离线与恢复")}</HelpTooltip>}>
                        {/* 包一层，避免卡片的 space-y 在设备组一行收起后还留着间距；间距改由展开内容的 pt-2.5 提供 */}
                        <div>
                          <NotifyRow label={tr("模式")}>
                            <ModePicker
                              value={deviceMode}
                              options={[{ value: 0, label: tr("不接收") }, { value: 3, label: tr("接收") }, { value: 1, label: tr("白名单") }, { value: 2, label: tr("黑名单") }]}
                              onChange={setDeviceMode}
                            />
                          </NotifyRow>
                          <Collapse isOpen={deviceMode === 1 || deviceMode === 2}>
                            <div className="pt-2.5">
                              <NotifyRow label={tr("名单")}>
                                <GroupMultiSelect
                                  placeholder={tr("搜索并选择{0}设备组", lastListModeRef.current === 1 ? tr("白名单") : tr("黑名单"))}
                                  options={deviceGroups}
                                  selected={selectedGroupIds}
                                  onToggle={toggleGroupSelected}
                                />
                              </NotifyRow>
                            </div>
                          </Collapse>
                        </div>
                      </NotifyCard>
                    </>
                  ) : (
                    <>
                      <NotifyCard title={<HelpTooltip content={tr("套餐即将到期时通过 Telegram 提醒您续费")}>{tr("套餐到期提醒")}</HelpTooltip>}>
                        <NotifyRow label={tr("模式")}>
                          <ModePicker value={expiryMode} options={RECEIVE_OPTIONS} onChange={setExpiryMode} />
                        </NotifyRow>
                      </NotifyCard>
                      <NotifyCard title={<HelpTooltip content={tr("套餐流量用量达到阈值时提醒您")}>{tr("流量即将用尽提醒")}</HelpTooltip>}>
                        <NotifyRow label={tr("模式")}>
                          <ModePicker value={flowMode} options={RECEIVE_OPTIONS} onChange={setFlowMode} />
                        </NotifyRow>
                      </NotifyCard>
                      <NotifyCard title={<HelpTooltip content={tr("自动续费成功或失败时通知您")}>{tr("自动续费结果")}</HelpTooltip>}>
                        <NotifyRow label={tr("模式")}>
                          <ModePicker value={renewMode} options={RECEIVE_OPTIONS} onChange={setRenewMode} />
                        </NotifyRow>
                      </NotifyCard>
                    </>
                  )}
                </div>
              </Collapse>
            </div>
          </ModalBody>
          <ModalFooter className="!px-4 sm:!px-6 pt-3">
            <Button size="sm" variant="bordered" className="dialog-btn rounded-md dark:bg-[#141414] dark:!border-[#424242] shadow-sm" onPress={() => onPushOpenChange()}>{tr("取消")}</Button>
            <Button size="sm" color="primary" className="dialog-btn rounded-md dark:bg-[#1668dc]" isLoading={pushSaving} onPress={handleSavePushSettings}>{tr("确定")}</Button>
          </ModalFooter>
        </ModalContent>
      </Modal>

      {/* 随机生成密码展示 */}
      <Modal isOpen={isGeneratedOpen} onOpenChange={() => {}} isDismissable={false} hideCloseButton classNames={{ base: "notice-dialog", body: "notice-body" }} scrollBehavior="inside" placement="center" backdrop="opaque">
        <ModalContent>
          <NoticeHeader kind="success">{tr("密码重置成功")}</NoticeHeader>
          <ModalBody className="space-y-3 text-sm">
            <p className="text-default-600">{tr("您的新密码为:")}</p>
            <button
              type="button"
              title={tr("点击复制")}
              aria-label={tr("复制新密码")}
              onClick={handleCopyGeneratedPassword}
              className="w-full px-3 py-2 rounded-medium bg-default-100 hover:bg-default-200 font-mono text-center text-base break-all transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              {generatedPassword}
            </button>
            <p className="text-xs text-default-500">{tr("请使用新密码重新登录。")}</p>
          </ModalBody>
          <ModalFooter>
            <Button size="sm" color="primary" onPress={handleGeneratedConfirm}>{tr("我已保存，重新登录")}</Button>
          </ModalFooter>
        </ModalContent>
      </Modal>

    </div>
  );
}

const Row = ({ label, value, action, valueClassName }: { label: ReactNode; value: string; action?: ReactNode; valueClassName?: string }) => (
  <div className="flex flex-wrap items-center gap-x-3.5 gap-y-2 leading-[22px] [&>span]:leading-[22px]">
    <span className="text-sm font-semibold text-foreground flex-shrink-0">{label}</span>
    {value && <span className={`text-sm ${valueClassName || 'text-foreground'}`}>{value}</span>}
    {action}
  </div>
);
