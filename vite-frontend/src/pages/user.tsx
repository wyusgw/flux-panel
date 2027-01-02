import { groupLabel, groupLabelWithId, type GroupLabelSource } from "@/utils/group-label";
import { saveShortcut } from "@/utils/save-shortcut";
import { copyText } from "@/utils/clipboard";
import { formatCleanupFailures } from "@/utils/cleanup";
import { locale, tr } from "../i18n/index.ts";
import { StepNumberInput } from "@/components/step-number-input";
import { UNLIMITED_QUOTA } from "@/utils/package-type";
import { formatFlow } from "@/utils/format-flow";
import { TipButton } from "@/components/tip-button";
import { SettingsDisclosure } from "@/components/settings-disclosure";
import { Collapse } from "@/components/collapse";
import { RuleSearchModal, EMPTY_RULE_SEARCH, countRuleSearch, matchRuleSearch, RuleSearchFilters } from "@/components/rule-search-modal";
import { getDeviceGroupList, getForwardList } from "@/api";
import { SyncOutlined, ControlOutlined, DeleteOutlined, DisconnectOutlined, FireOutlined, PaperClipOutlined, PauseCircleOutlined, PlayCircleOutlined, SafetyCertificateOutlined, SettingOutlined, ShoppingOutlined, UserOutlined, UserAddOutlined } from "@/components/ant-icons";
import React, { useState, useEffect, useMemo, useRef } from 'react';
import { Button } from "@heroui/button";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Input } from "@heroui/input";
import { 
  Table, 
  TableHeader, 
  TableColumn, 
  TableBody, 
  TableRow, 
  TableCell 
} from "@heroui/table";
import type { SortDescriptor } from "@heroui/table";
import { 
  Modal, 
  ModalContent, 
  ModalHeader,
  NoticeHeader,
  ModalBody, 
  ModalFooter,
  useDisclosure 
} from "@/components/draggable-modal";
import { Select, SelectItem } from "@/components/select";
import { Switch } from "@heroui/switch";
import { Checkbox } from "@heroui/checkbox";
import { Popover, PopoverTrigger, PopoverContent } from "@/components/popover";
import { TablePagination } from "@/components/table-pagination";
import { TimeWheelPicker } from "@/components/time-wheel-picker";
import { useMenuPermissions } from "@/utils/menu-permissions";
import { showErrorDialog, showApiFailure, showApiErrorToast } from "@/components/error-dialog";
import { HEADER_COLUMN_CLASS, HEADER_TABLE_CLASS_NAMES, TableHeaderFilter } from "@/components/table-header-filter";
import { nextSort, SortCarets } from "@/components/table-sort";
import { DateTimePicker } from "@/components/datetime-picker";

import toast from 'react-hot-toast';
import { 
  User,
  UserForm,
  UserTunnel,
  UserTunnelForm,
  Tunnel
} from '@/types';
import {
  getInvalidUsers,
  cleanInvalidUsers,
  getInvalidForwards,
  cleanInvalidForwards,
  getUserMenuPermissions,
  updateUserMenuPermissions,
  getDemoPermission,
  updateDemoPermission,
  restoreDemoChanges,
  commitDemoChanges,
  getAllUsers,
  createUser,
  updateUser,
  assignUserPackage,
  deleteUser,
  getTunnelList,
  assignUserTunnel,
  getUserTunnelList,
  removeUserTunnel,
  updateUserTunnel,
  resetUserFlow,
  getUserGroupList,
  getPackagePlanList
} from '@/api';
import { SearchIcon, EditIcon, DeleteIcon } from '@/components/icons';
import { EmptyState } from '@/components/empty-state';
import { ConfirmDialog } from '@/components/confirm-dialog';
import { FieldLabel, UnitField } from '@/components/form-field';
import { DayOfMonthPicker } from "@/components/day-of-month-picker";
import { daysInMonth, isTimeConfigured, formatExpiryTime } from "@/utils/time";


const getExpireStatus = (expTime: number) => {
  const now = Date.now();
  if (expTime < now) {
    return { color: 'danger' as const, text: tr("已过期") };
  }
  const diffDays = Math.ceil((expTime - now) / (1000 * 60 * 60 * 24));
  if (diffDays <= 7) {
    return { color: 'warning' as const, text: tr("{0}天后过期", diffDays) };
  }
  return { color: 'success' as const, text: tr("正常") };
};

// 用户列表的列定义：sortable 表头可点击排序；filter 表头带漏斗筛选（text 输入搜索，options 勾选）；
// 「显示列」里可以勾选要显示哪些列（操作列固定显示）
type UserColumn = { key: string; label: string; sortable: boolean; filter?: 'text' | 'options' };
const USER_COLUMNS: UserColumn[] = [
  { key: 'id', label: 'UID', sortable: true, filter: 'text' },
  { key: 'user', label: tr("用户名"), sortable: true, filter: 'text' },
  { key: 'expTime', label: tr("过期时间"), sortable: true },
  { key: 'flow', label: tr("流量"), sortable: true },
  { key: 'package', label: tr("套餐"), sortable: false, filter: 'options' },
  { key: 'group', label: tr("用户组"), sortable: false, filter: 'options' },
  { key: 'num', label: tr("最大规则数"), sortable: true },
  { key: 'wallet', label: tr("钱包余额"), sortable: true },
  { key: 'remark', label: tr("备注"), sortable: false },
  { key: 'actions', label: tr("操作"), sortable: false },
];
const USER_COLUMNS_STORAGE_KEY = 'user_table_visible_columns_v3';
// 筛选里表示「没有套餐 / 没有用户组」的选项值
const FILTER_NONE = 'none';

const STATUS_TEXT_CLASS: Record<string, string> = {
  success: 'text-success-600',
  warning: 'text-warning-600',
  danger: 'text-danger-600'
};

// 旧版会把到期账号写成 status=0、disableReason=2，管理员封禁才点亮封禁开关。
const isUserBanned = (user: User) => user.status === 0 && user.disableReason !== 2;

const calculateUserTotalUsedFlow = (user: User): number => {
  return (user.inFlow || 0) + (user.outFlow || 0);
};

const calculateTunnelUsedFlow = (tunnel: UserTunnel): number => {
  const inFlow = tunnel.inFlow || 0;
  const outFlow = tunnel.outFlow || 0;
  
  // 后端已按计费类型处理流量，前端直接使用入站+出站总和
  return inFlow + outFlow;
};

const USER_ROW_ACTIONS = "flex items-center gap-2 [&>button]:!border-1 [&>button]:rounded-md [&>button>svg]:size-3.5";
const USER_DIALOG_CLASSES = { base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" };

// randomUUID requires a secure context. getRandomValues also works on HTTP panels.
function generateUserPassword() {
  if (crypto.randomUUID) return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
}

function AddUserDialog({ isOpen, onClose, onCreated }: {
  isOpen: boolean;
  onClose: () => void;
  onCreated: () => void;
}) {
  const [username, setUsername] = useState('');
  const [saving, setSaving] = useState(false);
  const [password, setPassword] = useState('');
  const copyPassword = async () => {
    if (await copyText(password)) {
      toast.success(tr("已复制"));
    } else {
      toast.error(tr("复制失败，请手动复制"));
    }
  };

  const close = () => {
    if (saving) return;
    setUsername('');
    setPassword('');
    onClose();
  };

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (saving || password) return;
    const user = username.trim();
    if (!user) {
      toast.error(tr("用户名不能为空"));
      return;
    }
    setSaving(true);
    try {
      const pwd = generateUserPassword();
      const response = await createUser({
        user, pwd, status: 1, flow: 0, num: UNLIMITED_QUOTA,
        flowResetTime: 0, flowResetClock: '00:00', walletBalance: 0
      });
      if (response.code !== 0) {
        showApiErrorToast(response, tr("创建失败"));
        return;
      }
      setPassword(pwd);
      onCreated();
    } catch {
      toast.error(tr("创建失败"));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal isOpen={isOpen} onClose={close} placement="center" backdrop="opaque" hideCloseButton
      isDismissable={!saving && !password} isKeyboardDismissDisabled={saving || !!password}
      classNames={{
        base: password ? "notice-dialog" : USER_DIALOG_CLASSES.base,
        header: "leading-6 !pb-2",
        body: password ? "notice-body" : "dialog-form py-0",
        backdrop: "dark:bg-black/40",
      }}>
      <ModalContent>
        {password ? (
          <>
            <NoticeHeader>{tr("添加用户成功")}</NoticeHeader>
            <ModalBody>
              <p>{tr("用户创建成功，随机密码：")}</p>
              <button
                type="button"
                title={tr("点击复制")}
                aria-label={tr("复制新密码")}
                onClick={copyPassword}
                className="max-w-full self-start cursor-pointer select-all break-all text-left font-mono text-[13px] outline-none! focus-visible:underline"
              >
                {password}
              </button>
            </ModalBody>
            <ModalFooter>
              <Button autoFocus size="sm" color="primary" onPress={close}>{tr("知道了")}</Button>
            </ModalFooter>
          </>
        ) : (
          <>
            <ModalHeader>{tr("添加用户")}</ModalHeader>
            <ModalBody>
              <form id="add-user-form" onSubmit={submit}>
                <Input autoComplete="off" size="sm" variant="bordered"
                  aria-label={tr("用户名")} placeholder={tr("用户名")} startContent={<UserOutlined />}
                  value={username} onValueChange={setUsername} isReadOnly={saving}
                  classNames={{ inputWrapper: "px-3 dark:!border-[#424242]", input: "text-sm dark:placeholder:text-[#696969]" }} />
              </form>
            </ModalBody>
            <ModalFooter>
              <Button size="sm" variant="bordered" className="dialog-btn rounded-md shadow-sm dark:!border-[#424242] dark:bg-[#141414]" isDisabled={saving} onPress={close}>{tr("取消")}</Button>
              <Button size="sm" color="primary" className="dialog-btn rounded-md dark:bg-[#1668dc]" type="submit" form="add-user-form" isLoading={saving}>{tr("确定")}</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}

function TunnelName({ name }: { name: string }) {
  const [display, setDisplay] = useState<"closed" | "hover" | "pinned">("closed");

  return (
    <Popover
      placement="top"
      showArrow
      isNonModal
      isOpen={display !== "closed"}
      onOpenChange={(open) => {
        // 悬停已打开浮层时，首次按下触发器会收到关闭请求，改为固定显示。
        setDisplay(open || display === "hover" ? "pinned" : "closed");
      }}
    >
      <PopoverTrigger>
        <button
          type="button"
          className="block max-w-full truncate text-left hover:text-primary focus-visible:underline outline-0!"
          onPointerEnter={(event) => {
            if (event.pointerType === "mouse" && display === "closed") setDisplay("hover");
          }}
          onPointerLeave={() => setDisplay(current => current === "hover" ? "closed" : current)}
        >
          {name}
        </button>
      </PopoverTrigger>
      <PopoverContent className="max-w-[min(20rem,85vw)] break-all">{name}</PopoverContent>
    </Popover>
  );
}

interface UserPermissionDialogProps {
  title: string;
  user: User | null;
  isOpen: boolean;
  onClose: () => void;
  onSave?: () => void;
  saving?: boolean;
  children: React.ReactNode;
}

function UserPermissionDialog({
  title, user, isOpen, onClose, onSave, saving, children,
}: UserPermissionDialogProps) {
  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      size="sm"
      classNames={USER_DIALOG_CLASSES}
      scrollBehavior="outside"
      backdrop="opaque"
      placement="center"
      hideCloseButton
    >
      <ModalContent onKeyDownCapture={saveShortcut(onSave, saving)}>
        <ModalHeader className="break-all">
          {title}{user && ` ${user.user} (UID=${user.id})`}
        </ModalHeader>
        <ModalBody className="dialog-form min-w-0 gap-3 py-0">
          {children}
        </ModalBody>
        <ModalFooter>
          <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>
            {onSave ? tr("取消") : tr("关闭")}
          </Button>
          {onSave && (
            <Button size="sm" color="primary" className="dialog-btn" isLoading={saving} aria-keyshortcuts="Control+S Meta+S" onPress={onSave}>
              {tr("保存")}
            </Button>
          )}
        </ModalFooter>
      </ModalContent>
    </Modal>
  );
}

const ACCOUNT_SWITCH_CLASSES = {
  wrapper: "h-[22px] w-11 px-0.5",
  thumb: "size-[18px] group-data-[selected=true]:ms-[22px]",
};

// 套餐里编辑用户套餐时要用到的字段（接口返回的完整套餐里的一部分）
interface PackagePlanInfo {
  id: number;
  name: string;
  type?: string;
  groupId?: number | null;
  traffic?: number;
  durationDays?: number;
  maxRules?: number;
}

export default function UserPage() {
  // 状态管理
  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(true);
  // 搜索词只在前端按用户名/昵称/UID 过滤，输入时实时生效，不再每次输入都重新请求后端
  // 搜索规则：表格只显示拥有匹配规则的用户；null 表示没有在搜索
  const [ruleFilters, setRuleFilters] = useState(EMPTY_RULE_SEARCH);
  const [ruleMatchedUserIds, setRuleMatchedUserIds] = useState<Set<number> | null>(null);
  const [ruleSearchLoading, setRuleSearchLoading] = useState(false);
  const [ruleSearchGroups, setRuleSearchGroups] = useState<Array<{ id: number; name: string; direction?: string }>>([]);
  const [searchModalOpen, setSearchModalOpen] = useState(false);
  // 排序三态：升序 → 降序 → 取消（恢复默认的 UID 升序，表头不高亮）
  const [sortDescriptor, setSortDescriptor] = useState<SortDescriptor | undefined>(undefined);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  // 表头筛选：UID、用户名输入搜索，套餐、用户组勾选
  const [textFilters, setTextFilters] = useState<Record<string, string>>({ id: '', user: '' });
  const [optionFilters, setOptionFilters] = useState<Record<string, string[]>>({ package: [], group: [] });
  const [visibleColumnKeys, setVisibleColumnKeys] = useState<string[]>(() => {
    try {
      const current = localStorage.getItem(USER_COLUMNS_STORAGE_KEY);
      const saved = JSON.parse(current ?? localStorage.getItem('user_table_visible_columns_v2') ?? 'null');
      if (Array.isArray(saved)) return saved.filter((k: string) => USER_COLUMNS.some(c => c.key === k));
    } catch { /* 读取失败时使用默认列 */ }
    return USER_COLUMNS.map(c => c.key);
  });

  // 用户表单相关状态
  const { isOpen: isUserModalOpen, onOpen: onUserModalOpen, onClose: onUserModalClose } = useDisclosure();
  const addUser = useDisclosure();
  const [packageSettingsOpen, setPackageSettingsOpen] = useState(false);
  const originalWallet = useRef<number | null>(null);
  const originalUsedFlowCents = useRef<number | null>(null);
  const [usedFlowGiB, setUsedFlowGiB] = useState('0.00');
  // 流量重置日期是否选了「自定义」（仅界面状态：自定义时额外显示重置日期与重置时刻输入）
  const [customReset, setCustomReset] = useState(false);
  const [userForm, setUserForm] = useState<UserForm>({
    user: '',
    pwd: '',
    status: 1,
    flow: '0.00',
    num: null,
    expTime: null,
    flowResetTime: 0,
    flowResetClock: '00:00',
    groupId: null,
    packageId: null,
    walletBalance: 0,
    demoMode: 0,
    admin: false,
    remark: ''
  });
  const [invalidExpiry, setInvalidExpiry] = useState(false);
  const lastResetDay = daysInMonth();
  const showCustomReset = customReset || (userForm.flowResetTime > 0 &&
    (userForm.flowResetTime > lastResetDay || userForm.flowResetClock !== '00:00'));
  const [userFormLoading, setUserFormLoading] = useState(false);

  // 清理无效用户 / 无效规则：打开时先查出会被清理的内容，没有内容时确定按钮不可点
  const [cleanupTarget, setCleanupTarget] = useState<'users' | 'forwards' | null>(null);
  const [cleanupItems, setCleanupItems] = useState<string[]>([]);
  const [cleanupLoading, setCleanupLoading] = useState(false);

  // 账号的页面权限分配：普通用户和管理员显示不同的选项；只有全权限管理员能看到入口
  const { permissions: myMenuPermissions } = useMenuPermissions();
  const { isOpen: isMenuPermissionOpen, onOpen: onMenuPermissionOpen, onClose: onMenuPermissionClose } = useDisclosure();
  const [menuPermissionUser, setMenuPermissionUser] = useState<User | null>(null);
  const [menuPermissionOptions, setMenuPermissionOptions] = useState<{ code: string; label: string }[]>([]);
  const [menuPermissionSelected, setMenuPermissionSelected] = useState<string[]>([]);
  const [menuPermissionSaving, setMenuPermissionSaving] = useState(false);

  // 演示账号的权限分配（只有开启演示模式的账号才显示入口）
  const { isOpen: isPermissionOpen, onOpen: onPermissionOpen, onClose: onPermissionClose } = useDisclosure();
  const [permissionUser, setPermissionUser] = useState<User | null>(null);
  const [permissionOptions, setPermissionOptions] = useState<{ code: string; label: string }[]>([]);
  const [permissionAreas, setPermissionAreas] = useState<string[]>([]);
  const [permissionRestoreTime, setPermissionRestoreTime] = useState<string | null>(null);
  const [permissionPending, setPermissionPending] = useState(0);
  const [permissionNextTime, setPermissionNextTime] = useState<number | null>(null);
  const [permissionBusy, setPermissionBusy] = useState(false);
  // 功能未开启的区域不显示，但已勾选的仍随保存提交，功能重新开启后恢复
  const visiblePermissionAreas = permissionAreas.filter(code => permissionOptions.some(option => option.code === code));

  // 用户组 / 套餐
  const [userGroups, setUserGroups] = useState<GroupLabelSource[]>([]);
  const [packagePlans, setPackagePlans] = useState<PackagePlanInfo[]>([]);
  // 可叠加流量包只是加流量，不作为用户的套餐（否则自动续费会反复购买它），不出现在给用户指定套餐的下拉里
  const assignablePlans = packagePlans.filter(plan => plan.type !== 'traffic_stack');

  // 编辑用户套餐（操作列的购物袋图标）：只更换用户绑定的套餐，不改动流量、规则数、到期时间等额度
  const { isOpen: isPackageModalOpen, onOpen: onPackageModalOpen, onClose: onPackageModalClose } = useDisclosure();
  const [packageTarget, setPackageTarget] = useState<User | null>(null);
  const [packageSelection, setPackageSelection] = useState<string>('');
  const currentPackageSelected = packageSelection !== '' && packageSelection === String(packageTarget?.packageId);
  // 选中套餐后要把套餐里的哪些内容更新到用户身上（默认都不勾选，只更换绑定的套餐）
  const [applyFlow, setApplyFlow] = useState(false);
  const [applyGroup, setApplyGroup] = useState(false);
  const [applyRules, setApplyRules] = useState(false);
  const [applyExpire, setApplyExpire] = useState(false);
  const [applyLimits, setApplyLimits] = useState(false);
  const [packageSaving, setPackageSaving] = useState(false);

  // 隧道权限管理相关状态
  const { isOpen: isTunnelModalOpen, onOpen: onTunnelModalOpen, onClose: onTunnelModalClose } = useDisclosure();
  const [currentUser, setCurrentUser] = useState<User | null>(null);
  const [userTunnels, setUserTunnels] = useState<UserTunnel[]>([]);
  const [tunnelListLoading, setTunnelListLoading] = useState(false);  
  
  // 分配新隧道权限相关状态
  const [tunnelForm, setTunnelForm] = useState<UserTunnelForm>({ tunnelId: null });
  const [assignLoading, setAssignLoading] = useState(false);

  // 删除确认相关状态
  const { isOpen: isDeleteModalOpen, onOpen: onDeleteModalOpen, onClose: onDeleteModalClose } = useDisclosure();
  const [userToDelete, setUserToDelete] = useState<User | null>(null);

  // 删除隧道权限确认相关状态
  const { isOpen: isDeleteTunnelModalOpen, onOpen: onDeleteTunnelModalOpen, onClose: onDeleteTunnelModalClose } = useDisclosure();
  const [tunnelToDelete, setTunnelToDelete] = useState<UserTunnel | null>(null);

  // 重置流量确认相关状态
  const { isOpen: isResetFlowModalOpen, onOpen: onResetFlowModalOpen, onClose: onResetFlowModalClose } = useDisclosure();
  const [userToReset, setUserToReset] = useState<User | null>(null);
  const [resetFlowLoading, setResetFlowLoading] = useState(false);

  // 重置隧道流量确认相关状态
  const { isOpen: isResetTunnelFlowModalOpen, onOpen: onResetTunnelFlowModalOpen, onClose: onResetTunnelFlowModalClose } = useDisclosure();
  const [tunnelToReset, setTunnelToReset] = useState<UserTunnel | null>(null);
  const [resetTunnelFlowLoading, setResetTunnelFlowLoading] = useState(false);

  // 其他数据
  const [tunnels, setTunnels] = useState<Tunnel[]>([]);

  // 生命周期
  useEffect(() => {
    loadUsers();
    loadTunnels();
    loadUserGroups();
    loadPackagePlans();
  }, []);

  // 数据加载函数
  const loadUsers = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const response = await getAllUsers({ current: 1, size: 1000, keyword: '' });
      
      if (response.code === 0) {
        const data = response.data || {};
        setUsers(data || []);
      } else {
        toast.error(tr(response.msg || "获取用户列表失败"));
      }
    } catch (error) {
      toast.error(tr("获取用户列表失败"));
    } finally {
      setLoading(false);
    }
  };

  const loadTunnels = async () => {
    try {
      const response = await getTunnelList();
      if (response.code === 0) {
        setTunnels(response.data || []);
      }
    } catch (error) {
      console.error('获取隧道列表失败:', error);
    }
  };

  const loadUserGroups = async () => {
    try {
      const response = await getUserGroupList();
      if (response.code === 0) {
        setUserGroups(response.data || []);
      }
    } catch (error) {
      console.error('获取用户组列表失败:', error);
    }
  };

  const loadPackagePlans = async () => {
    try {
      const response = await getPackagePlanList();
      if (response.code === 0) {
        setPackagePlans(response.data || []);
      }
    } catch (error) {
      console.error('获取套餐列表失败:', error);
    }
  };

  const loadUserTunnels = async (userId: number) => {
    setTunnelListLoading(true);
    try {
      const response = await getUserTunnelList({ userId });
      if (response.code === 0) {
        setUserTunnels(response.data || []);
      } else {
        toast.error(tr(response.msg || "获取隧道权限列表失败"));
      }
    } catch (error) {
      toast.error(tr("获取隧道权限列表失败"));
    } finally {
      setTunnelListLoading(false);
    }
  };

  // 用户管理操作
  const handleEditPackage = (user: User) => {
    setPackageTarget(user);
    setPackageSelection(user.packageId ? String(user.packageId) : '');
    setApplyFlow(false); setApplyGroup(false); setApplyRules(false); setApplyExpire(false); setApplyLimits(false);
    onPackageModalOpen();
  };

  const handleSavePackage = async () => {
    if (!packageTarget) return;
    const plan = packagePlans.find(p => String(p.id) === packageSelection);
    if (!plan) {
      showApiFailure(tr("用户套餐更新"), { code: 400, msg: tr("请选择套餐") });
      return;
    }
    setPackageSaving(true);
    try {
      const response = await assignUserPackage({
        id: packageTarget.id,
        packageId: plan.id,
        flow: applyFlow,
        group: applyGroup,
        rules: applyRules,
        expiry: applyExpire,
        expectedExpTime: applyExpire ? packageTarget.expTime ?? null : undefined,
        limits: applyLimits && plan.id === packageTarget.packageId,
      });
      if (response.code === 0) {
        toast.success(tr("套餐已更新"));
        onPackageModalClose();
        loadUsers(false);
      } else {
        showApiFailure(tr("用户套餐更新"), response);
      }
    } catch (error) {
      showApiFailure(tr("用户套餐更新"), null);
    } finally {
      setPackageSaving(false);
    }
  };

  const handleEdit = (user: User) => {
    originalWallet.current = user.walletBalance ?? 0;
    const usedFlow = calculateUserTotalUsedFlow(user) / 1024 ** 3;
    originalUsedFlowCents.current = Math.round(usedFlow * 100);
    setUsedFlowGiB((originalUsedFlowCents.current / 100).toFixed(2));
    setInvalidExpiry(false);
    setPackageSettingsOpen(false);
    setUserForm({
      id: user.id,
      name: user.name,
      user: user.user,
      pwd: '',
      status: isUserBanned(user) ? 0 : 1,
      flow: user.flow.toFixed(2),
      num: user.num,
      expTime: user.expTime ? new Date(user.expTime) : null,
      flowResetTime: user.flowResetTime ?? 0,
      flowResetClock: user.flowResetClock || '00:00',
      groupId: user.groupId ?? null,
      packageId: user.packageId ?? null,
      walletBalance: user.walletBalance ?? 0,
      remark: user.remark ?? '',
      demoMode: user.roleId === 0 ? (user.demoMode ?? 0) : 0,
      admin: user.roleId === 0
    });
    setCustomReset(false);
    onUserModalOpen();
  };

  const handleOpenCleanup = async (target: 'users' | 'forwards') => {
    const res = target === 'users' ? await getInvalidUsers() : await getInvalidForwards();
    if (res.code !== 0) {
      toast.error(tr(res.msg || "获取清理内容失败"));
      return;
    }
    setCleanupItems((res.data || []).map((item: { user?: string; name?: string; id: number }) => item.user ?? item.name ?? `#${item.id}`));
    setCleanupTarget(target);
  };

  const handleConfirmCleanup = async () => {
    setCleanupLoading(true);
    const res = cleanupTarget === 'users' ? await cleanInvalidUsers() : await cleanInvalidForwards();
    setCleanupLoading(false);
    if (res.code !== 0) {
      showApiErrorToast(res, tr("清理失败"));
      return;
    }
    const failures = formatCleanupFailures(res.data, tr);
    if (failures.length > 0) {
      showErrorDialog({ title: tr("已清理 {0} 项，{1} 项失败", res.data?.deleted ?? 0, failures.length), message: failures.join('\n') });
    } else {
      toast.success(tr("已清理 {0} 项", res.data?.deleted ?? 0));
    }
    setCleanupTarget(null);
    loadUsers(false);
  };

  const handleOpenMenuPermission = async (target: User) => {
    const res = await getUserMenuPermissions(target.id);
    if (res.code !== 0) {
      showApiErrorToast(res, tr("获取权限分配失败"));
      return;
    }
    setMenuPermissionUser(target);
    setMenuPermissionOptions(res.data.options || []);
    setMenuPermissionSelected(res.data.selected || []);
    onMenuPermissionOpen();
  };

  const handleSaveMenuPermission = async () => {
    if (!menuPermissionUser) return;
    setMenuPermissionSaving(true);
    const res = await updateUserMenuPermissions(menuPermissionUser.id, menuPermissionSelected);
    setMenuPermissionSaving(false);
    if (res.code === 0) {
      toast.success(tr("权限分配已保存"));
      onMenuPermissionClose();
    } else {
      showApiErrorToast(res, tr("保存失败"));
    }
  };

  const loadPermission = async (target: User) => {
    const res = await getDemoPermission(target.id);
    if (res.code !== 0) {
      showApiErrorToast(res, tr("获取演示权限分配失败"));
      return false;
    }
    setPermissionOptions(res.data.options || []);
    setPermissionAreas(res.data.areas || []);
    setPermissionRestoreTime(res.data.restoreTime ?? null);
    setPermissionPending(res.data.pendingCount ?? 0);
    setPermissionNextTime(res.data.nextRestoreTime ?? null);
    return true;
  };

  const handleOpenPermission = async (target: User) => {
    setPermissionUser(target);
    if (await loadPermission(target)) onPermissionOpen();
  };

  const handleSavePermission = async () => {
    if (!permissionUser) return;
    setPermissionBusy(true);
    const res = await updateDemoPermission({ id: permissionUser.id, areas: permissionAreas, restoreTime: permissionRestoreTime });
    setPermissionBusy(false);
    if (res.code === 0) {
      toast.success(tr("演示权限分配已保存"));
      onPermissionClose();
    } else {
      showApiErrorToast(res, tr("保存失败"));
    }
  };

  const handlePermissionAction = async (action: 'restore' | 'commit') => {
    if (!permissionUser) return;
    setPermissionBusy(true);
    const res = action === 'restore' ? await restoreDemoChanges(permissionUser.id) : await commitDemoChanges(permissionUser.id);
    if (res.code === 0) {
      toast.success(action === 'restore' ? tr("已恢复") : tr("已设为初始配置"));
      await loadPermission(permissionUser);
    } else {
      showApiErrorToast(res, tr("操作失败"));
    }
    setPermissionBusy(false);
  };

  const handleDelete = (user: User) => {
    setUserToDelete(user);
    onDeleteModalOpen();
  };

  const handleConfirmDelete = async () => {
    if (!userToDelete) return;

    try {
      const response = await deleteUser(userToDelete.id);
      loadUsers();
      if (response.code === 0) {
        toast.success(tr("删除成功"));
        onDeleteModalClose();
        setUserToDelete(null);
      } else {
        showApiErrorToast(response, tr("删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    }
  };

  const handleSubmitUser = async () => {
    if (invalidExpiry) return;
    if (!userForm.user) {
      toast.error(tr("请填写完整信息"));
      return;
    }
    const availableFlow = Number(userForm.flow);
    if (!Number.isFinite(availableFlow) || Math.round(availableFlow * 100) / 100 !== availableFlow || availableFlow < 0) {
      toast.error(tr("可用流量最多支持两位小数"));
      return;
    }
    const editedUsedFlow = Number(usedFlowGiB);
    if (userForm.id && (!Number.isFinite(editedUsedFlow) || editedUsedFlow < 0 || Math.round(editedUsedFlow * 100) / 100 !== editedUsedFlow)) {
      toast.error(tr("已用流量须为非负数，最多支持两位小数"));
      return;
    }

    setUserFormLoading(true);
    try {
      const submitData: any = {
        ...userForm,
        flow: availableFlow,
        num: userForm.num ?? UNLIMITED_QUOTA,
        expTime: userForm.expTime ? userForm.expTime.getTime() : null
      };

      if (submitData.walletBalance === originalWallet.current) {
        delete submitData.walletBalance;
      }
      if (userForm.id && Math.round(editedUsedFlow * 100) !== originalUsedFlowCents.current) {
        submitData.usedFlowGiB = editedUsedFlow;
      }
      if (!submitData.pwd) {
        delete submitData.pwd;
      }

      const response = await updateUser(submitData);
      
      if (response.code === 0) {
        toast.success(tr("更新成功"));
        onUserModalClose();
        loadUsers();
      } else {
        showApiErrorToast(response, tr("更新失败"));
      }
    } catch (error) {
      toast.error(tr("更新失败"));
    } finally {
      setUserFormLoading(false);
    }
  };

  // 跳转到独立的"管理转发规则"页（/userforward，与普通用户自己使用的 /forward 是两个页面），
  // 代该用户查看/新增/编辑/删除转发规则；在新窗口打开，管理员可同时保留用户管理列表
  const openRuleSearch = async () => {
    setSearchModalOpen(true);
    // 入口、出口的选项；取不到时下拉框为空，其他条件仍可用
    try {
      const res = await getDeviceGroupList();
      if (res.code === 0) setRuleSearchGroups(res.data || []);
    } catch (error) {
      console.warn('获取设备组失败', error);
    }
  };

  const applyRuleSearch = async (filters: RuleSearchFilters) => {
    if (countRuleSearch(filters) === 0) {
      setRuleFilters(EMPTY_RULE_SEARCH);
      setRuleMatchedUserIds(null);
      setPage(1);
      setSearchModalOpen(false);
      return;
    }
    setRuleSearchLoading(true);
    try {
      const res = await getForwardList();
      if (res.code !== 0) { toast.error(tr(res.msg || "搜索规则失败")); return; }
      const rules: Array<Parameters<typeof matchRuleSearch>[0] & { userId?: number }> = res.data || [];
      setRuleFilters(filters);
      setRuleMatchedUserIds(new Set(rules.filter(rule => matchRuleSearch(rule, filters)).map(rule => Number(rule.userId))));
      setPage(1);
      setSearchModalOpen(false);
    } catch (error) {
      toast.error(tr("搜索规则失败"));
    } finally {
      setRuleSearchLoading(false);
    }
  };

  const handleManageForwards = (user: User) => {
    window.open(`/userforward?userId=${user.id}&userName=${encodeURIComponent(user.user)}`, '_blank');
  };

  // 隧道权限管理操作
  const handleManageTunnels = (user: User) => {
    setCurrentUser(user);
    setTunnelForm({ tunnelId: null });
    onTunnelModalOpen();
    loadUserTunnels(user.id);
  };

  const handleAssignTunnel = async () => {
    if (!tunnelForm.tunnelId || !currentUser) {
      toast.error(tr("请选择隧道"));
      return;
    }

    setAssignLoading(true);
    try {
      const response = await assignUserTunnel({
        userId: currentUser.id,
        tunnelId: tunnelForm.tunnelId
      });

      if (response.code === 0) {
        toast.success(tr("分配成功"));
        setTunnelForm({ tunnelId: null });
        loadUserTunnels(currentUser.id);
      } else {
        showApiErrorToast(response, tr("分配失败"));
      }
    } catch (error) {
      toast.error(tr("分配失败"));
    } finally {
      setAssignLoading(false);
    }
  };

  const handleToggleTunnelStatus = async (userTunnel: UserTunnel) => {
    try {
      const response = await updateUserTunnel({
        id: userTunnel.id,
        status: userTunnel.status === 1 ? 0 : 1
      });

      if (response.code === 0) {
        toast.success(userTunnel.status === 1 ? tr("已禁用") : tr("已启用隧道权限，已暂停的规则可在转发管理中手动启动"));
        if (currentUser) {
          loadUserTunnels(currentUser.id);
        }
      } else {
        showApiErrorToast(response, tr("更新失败"));
      }
    } catch (error) {
      toast.error(tr("更新失败"));
    }
  };

  const handleRemoveTunnel = (userTunnel: UserTunnel) => {
    setTunnelToDelete(userTunnel);
    onDeleteTunnelModalOpen();
  };

  const handleConfirmRemoveTunnel = async () => {
    if (!tunnelToDelete) return;

    try {
      const response = await removeUserTunnel({ id: tunnelToDelete.id });
      if (currentUser) {
        loadUserTunnels(currentUser.id);
      }
      if (response.code === 0) {
        toast.success(tr("删除成功"));
        onDeleteTunnelModalClose();
        setTunnelToDelete(null);
      } else {
        showApiErrorToast(response, tr("删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    }
  };

  // 重置流量相关函数
  const handleResetFlow = (user: User) => {
    setUserToReset(user);
    onResetFlowModalOpen();
  };

  const handleConfirmResetFlow = async () => {
    if (!userToReset) return;

    setResetFlowLoading(true);
    try {
      const response = await resetUserFlow({ 
        id: userToReset.id, 
        type: 1 // 1表示重置用户流量
      });
      
      if (response.code === 0) {
        toast.success(tr("账号流量已重置"));
        onResetFlowModalClose();
        setUserToReset(null);
        loadUsers(); // 重新加载用户列表
      } else {
        showApiFailure(tr("重置账号流量"), response);
      }
    } catch {
      showApiFailure(tr("重置账号流量"), null);
    } finally {
      setResetFlowLoading(false);
    }
  };

  // 隧道流量重置相关函数
  const handleResetTunnelFlow = (userTunnel: UserTunnel) => {
    setTunnelToReset(userTunnel);
    onResetTunnelFlowModalOpen();
  };

  const handleConfirmResetTunnelFlow = async () => {
    if (!tunnelToReset) return;

    setResetTunnelFlowLoading(true);
    try {
      const response = await resetUserFlow({ 
        id: tunnelToReset.id, 
        type: 2 // 2表示重置隧道流量
      });
      
      if (response.code === 0) {
        toast.success(tr("隧道流量已重置"));
        onResetTunnelFlowModalClose();
        setTunnelToReset(null);
        if (currentUser) {
          loadUserTunnels(currentUser.id); // 重新加载隧道权限列表
        }
      } else {
        showApiFailure(tr("重置隧道流量"), response);
      }
    } catch {
      showApiFailure(tr("重置隧道流量"), null);
    } finally {
      setResetTunnelFlowLoading(false);
    }
  };

  // 过滤数据
  const availableTunnels = tunnels.filter(
    tunnel => !userTunnels.some(ut => ut.tunnelId === tunnel.id)
  );

  const groupNameOf = (groupId?: number | null) => {
    if (!groupId) return tr("未分组");
    return groupLabel(userGroups.find(g => g.id === groupId) ?? { id: groupId });
  };

  const membershipIds = (user: User) => user.groupIds ?? (user.groupId ? [user.groupId] : []);
  const membershipNames = (user: User) => membershipIds(user).map(groupNameOf).join(tr("、")) || tr("未分组");

  const packageNameOf = (packageId?: number | null) => {
    if (!packageId) return null;
    return packagePlans.find(p => p.id === packageId)?.name || `#${packageId}`;
  };

  // 搜索过滤 + 排序 + 分页都在前端完成
  const sortedUsers = useMemo(() => {
    const filtered = ruleMatchedUserIds ? users.filter(u => ruleMatchedUserIds.has(u.id)) : users;
    const idKeyword = textFilters.id.trim();
    const nameKeyword = textFilters.user.trim().toLowerCase();
    const headerFiltered = filtered.filter(u =>
      (!idKeyword || String(u.id).includes(idKeyword)) &&
      (!nameKeyword || `${u.user} ${u.name || ''}`.toLowerCase().includes(nameKeyword)) &&
      (optionFilters.package.length === 0 || optionFilters.package.includes(u.packageId ? String(u.packageId) : FILTER_NONE)) &&
      (optionFilters.group.length === 0 || (u.groupId ? membershipIds(u).some(id => optionFilters.group.includes(String(id))) : optionFilters.group.includes(FILTER_NONE)))
    );
    const valueOf = (u: User): string | number => {
      switch (sortDescriptor?.column) {
        case 'user': return (u.name || u.user || '').toLowerCase();
        case 'expTime': return u.expTime || Number.MAX_SAFE_INTEGER; // 永久排在最后
        case 'flow': return calculateUserTotalUsedFlow(u);
        case 'package': return packageNameOf(u.packageId) || '';
        case 'group': return membershipNames(u);
        case 'num': return u.num;
        case 'wallet': return u.walletBalance ?? 0;
        default: return u.id;
      }
    };
    const dir = sortDescriptor?.direction === 'descending' ? -1 : 1;
    return [...headerFiltered].sort((x, y) => {
      const vx = valueOf(x), vy = valueOf(y);
      if (typeof vx === 'string' && typeof vy === 'string') return vx.localeCompare(vy, locale) * dir;
      return ((vx as number) - (vy as number)) * dir;
    });
  }, [users, ruleMatchedUserIds, textFilters, optionFilters, sortDescriptor, userGroups, packagePlans]);

  const lastPage = Math.max(1, Math.ceil(sortedUsers.length / pageSize));
  useEffect(() => {
    setPage(current => Math.min(current, lastPage));
  }, [lastPage]);

  // 表格按行对象缓存单元格，对象不变就不会重新渲染：排序变化时要生成新的行对象，当前排序列的高亮才会更新
  const pagedUsers = useMemo(
    () => sortedUsers.slice((page - 1) * pageSize, page * pageSize).map(user => ({ ...user })),
    [sortedUsers, page, pageSize, sortDescriptor]
  );

  // 表格按列对象缓存表头内容，对象不变就不会重新渲染：筛选、排序或选项变化时要生成新的列对象，否则漏斗高亮和筛选值不会更新
  const visibleColumns = useMemo(
    () => USER_COLUMNS.filter(c => c.key === 'actions' || visibleColumnKeys.includes(c.key)).map(c => ({ ...c })),
    [visibleColumnKeys, textFilters, optionFilters, sortDescriptor, packagePlans, userGroups]
  );

  const toggleColumn = (key: string, checked: boolean) => {
    const next = checked ? [...visibleColumnKeys, key] : visibleColumnKeys.filter(k => k !== key);
    setVisibleColumnKeys(next);
    try { localStorage.setItem(USER_COLUMNS_STORAGE_KEY, JSON.stringify(next)); } catch { /* 存储不可用时仅本次生效 */ }
  };

  // 表头：标题 + 排序图标 + 筛选漏斗
  const renderHeaderFilter = (column: UserColumn) => {
    if (column.filter === 'text') {
      return (
        <TableHeaderFilter
          type="text"
          label={column.label}
          text={textFilters[column.key] ?? ''}
          onTextChange={(value) => { setTextFilters(prev => ({ ...prev, [column.key]: value })); setPage(1); }}
          onClear={() => { setTextFilters(prev => ({ ...prev, [column.key]: '' })); setPage(1); }}
        />
      );
    }
    const options = column.key === 'package'
      ? [{ value: FILTER_NONE, label: tr("无套餐") }, ...packagePlans.map(plan => ({ value: String(plan.id), label: plan.name }))]
      : [{ value: FILTER_NONE, label: tr("未分组") }, ...userGroups.map(group => ({ value: String(group.id), label: groupLabel(group) }))];
    return (
      <TableHeaderFilter
        type="options"
        label={column.label}
        options={options}
        selected={optionFilters[column.key] ?? []}
        onSelectedChange={(values) => { setOptionFilters(prev => ({ ...prev, [column.key]: values })); setPage(1); }}
        onClear={() => { setOptionFilters(prev => ({ ...prev, [column.key]: [] })); setPage(1); }}
      />
    );
  };

  // 单元格渲染：按列 key 输出对应内容
  const renderUserCell = (user: User, key: string): React.ReactNode => {
    const expStatus = isTimeConfigured(user.expTime) ? getExpireStatus(user.expTime) : null;
    const usedFlow = calculateUserTotalUsedFlow(user);
    // 没有流量配额（0）或已用完时用橙色提醒
    const flowWarning = user.flow !== UNLIMITED_QUOTA && (user.flow <= 0 || usedFlow >= user.flow * 1024 * 1024 * 1024);
    switch (key) {
      case 'id':
        return String(user.id);
      case 'user':
        return (
          <div className="min-w-24">
            <p className="text-foreground">{user.name || user.user}</p>
            {user.name && <p className="mt-0.5 text-xs text-default-500">@{user.user}</p>}
          </div>
        );
      case 'expTime':
        return isTimeConfigured(user.expTime) ? (
          <div className="min-w-30">
            <p className={`text-sm whitespace-nowrap ${(expStatus && expStatus.color !== 'success') || flowWarning ? 'text-warning-600' : ''}`}>{new Date(user.expTime).toLocaleString(locale, { hour12: true })}</p>
            {/* 已过期的不再写「已过期」，日期本身已是橙色；流量用完时日期同样橙色（与个人中心一致）；快到期的仍提示「N天后过期」 */}
            {expStatus && expStatus.color === 'warning' && <p className="mt-0.5 text-xs text-warning-600">{expStatus.text}</p>}
          </div>
        ) : (
          // 没配置到期时间（为空或留空）时显示 1970/1/1 上午8:00:00，颜色与已过期一致
          <p className="text-sm whitespace-nowrap text-warning-600">{formatExpiryTime(user.expTime)}</p>
        );
      case 'flow':
        return (
          <div className="min-w-32">
            <p
              className={`whitespace-nowrap ${flowWarning ? 'text-orange-500' : ''}`}
              title={user.flowResetTime ? tr("每月 {0} 日{1}重置", user.flowResetTime, user.flowResetClock && user.flowResetClock !== '00:00' ? ` ${user.flowResetClock}` : '') : tr("不重置")}
            >
              {(usedFlow / (1024 * 1024 * 1024)).toFixed(2)} GiB / {Number(user.flow).toFixed(2)} GiB
            </p>
          </div>
        );
      case 'package':
        return packageNameOf(user.packageId) || <span className="text-default-500">—</span>;
      case 'group':
        return membershipNames(user);
      case 'num':
        return user.num;
      case 'wallet':
        return <span className="whitespace-nowrap">{Number(user.walletBalance ?? 0)} {tr("元")}</span>;
      case 'remark':
        return user.remark
          ? <span className="block max-w-48 truncate" title={user.remark}>{user.remark}</span>
          : null;
      default:
        return (
          <div className={USER_ROW_ACTIONS}>
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleManageForwards(user)} isDisabled={user.roleId === 0} title={tr("管理转发规则")}>
              <PaperClipOutlined />
            </TipButton>
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleManageTunnels(user)} title={tr("隧道权限")} aria-label={tr("隧道权限")}>
              <DisconnectOutlined />
            </TipButton>
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleEdit(user)} title={tr("编辑")}>
              <EditIcon />
            </TipButton>
            {myMenuPermissions === null && (
              <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleOpenMenuPermission(user)} title={tr("权限分配")} aria-label={tr("权限分配")}>
                <ControlOutlined />
              </TipButton>
            )}
            {user.demoMode === 1 && user.roleId === 0 && (
              <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleOpenPermission(user)} title={tr("演示权限分配")} aria-label={tr("演示权限分配")}>
                <SafetyCertificateOutlined />
              </TipButton>
            )}
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleEditPackage(user)} isDisabled={user.roleId === 0} title={tr("编辑用户套餐")}>
              <ShoppingOutlined />
            </TipButton>
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleResetFlow(user)} title={tr("重置账号流量")}>
              <FireOutlined />
            </TipButton>
            <TipButton isIconOnly size="sm" variant="bordered" onPress={() => handleDelete(user)} isDisabled={user.roleId === 0 && user.demoMode !== 1} title={tr("删除")}>
              <DeleteIcon />
            </TipButton>
          </div>
        );
    }
  };

  const editingUser = users.find(user => user.id === userForm.id);

  const packageSettings = (
    <div className="space-y-4">
      <div>
        <FieldLabel>{tr("套餐")}</FieldLabel>
        <Select listboxProps={{ emptyContent: <EmptyState compact /> }}
          aria-label={tr("套餐")} variant="bordered" placeholder={tr("无套餐")}
          selectedKeys={userForm.packageId ? [userForm.packageId.toString()] : []}
          onSelectionChange={(keys) => {
            const value = Array.from(keys)[0] as string;
            setUserForm(prev => ({ ...prev, packageId: value ? Number(value) : null }));
          }}
        >
          {assignablePlans.map(plan => (
            <SelectItem key={plan.id.toString()} textValue={plan.name}>
              {plan.name}
            </SelectItem>
          ))}
        </Select>
      </div>
      <div>
        <FieldLabel>{tr("流量重置日期")}</FieldLabel>
        <Select listboxProps={{ emptyContent: <EmptyState compact /> }}
          aria-label={tr("流量重置日期")} variant="bordered"
          selectedKeys={[showCustomReset ? 'custom' : userForm.flowResetTime.toString()]}
          onSelectionChange={(keys) => {
            const value = Array.from(keys)[0] as string;
            if (!value) return;
            if (value === 'custom') {
              // 选择「自定义」：沿用当前已选的重置日（原先是「不重置」则默认每月 1 日），重置时刻由下方输入框决定
              setCustomReset(true);
              setUserForm(prev => ({ ...prev, flowResetTime: prev.flowResetTime > 0 ? prev.flowResetTime : 1 }));
            } else {
              // 选择固定的每月几号或「不重置」：重置时刻恢复为默认 0 点
              setCustomReset(false);
              setUserForm(prev => ({ ...prev, flowResetTime: Number(value), flowResetClock: '00:00' }));
            }
          }}
        >
          {[
            { key: '0', label: tr("不重置") },
            { key: 'custom', label: tr("自定义") },
            ...Array.from({ length: lastResetDay }, (_, i) => ({ key: String(i + 1), label: tr("每月{0}号", i + 1) })),
          ].map(option => <SelectItem key={option.key}>{option.label}</SelectItem>)}
        </Select>
        <Collapse isOpen={showCustomReset}>
          <div className="space-y-4 pt-4">
            <div>
              <FieldLabel>{tr("自定义重置日期")}</FieldLabel>
              <DayOfMonthPicker
                value={String(userForm.flowResetTime)}
                onChange={(value) => setUserForm(prev => ({ ...prev, flowResetTime: Number(value) }))}
              />
            </div>
            <div>
              <FieldLabel>{tr("自定义重置时刻")}</FieldLabel>
              <Input
                aria-label={tr("自定义重置时刻")} variant="bordered" type="time"
                value={userForm.flowResetClock}
                onChange={(e) => setUserForm(prev => ({ ...prev, flowResetClock: e.target.value || '00:00' }))}
              />
            </div>
          </div>
        </Collapse>
      </div>
    </div>
  );

  return (
    
      <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
        <Card className="management-table-card w-full">
          <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
            <h1 className="text-base font-semibold text-foreground">{tr("用户管理")}</h1>
            <Popover placement="bottom-end">
              <PopoverTrigger>
                <Button size="sm" variant="bordered" className="border-1 border-dashed border-default-300 h-7 font-normal text-sm" startContent={<SettingOutlined />}>{tr("显示列")}</Button>
              </PopoverTrigger>
              <PopoverContent>
                <div className="p-2 flex flex-col gap-2">
                  {USER_COLUMNS.filter(c => c.key !== 'actions').map(c => (
                    <Checkbox
                      key={c.key}
                      size="sm"
                      isSelected={visibleColumnKeys.includes(c.key)}
                      onValueChange={(checked) => toggleColumn(c.key, checked)}
                    >
                      {c.label}
                    </Checkbox>
                  ))}
                </div>
              </PopoverContent>
            </Popover>
          </CardHeader>
          <CardBody className="p-6 gap-3.5">
            <div className="flex flex-wrap items-center gap-3.5 [&>*]:shrink-0 [&>button]:!border-1 [&>button]:!font-normal [&>button]:!text-sm">
              <Button size="sm" variant="bordered" onPress={addUser.onOpen} startContent={<UserAddOutlined />}>{tr("添加用户")}</Button>
              <Button size="sm" variant="bordered" onPress={openRuleSearch} startContent={<SearchIcon />}>
                {countRuleSearch(ruleFilters) > 0 ? tr("搜索规则（{0}）", countRuleSearch(ruleFilters)) : tr("搜索规则")}
              </Button>
              <Button size="sm" variant="bordered" onPress={() => handleOpenCleanup('users')} startContent={<DeleteOutlined />}>{tr("清理无效用户")}</Button>
              <Button size="sm" variant="bordered" onPress={() => handleOpenCleanup('forwards')} startContent={<DeleteOutlined />}>{tr("清理无效规则")}</Button>
              <Button size="sm" variant="bordered" startContent={<SyncOutlined />} isDisabled={loading} onPress={() => loadUsers()}>{tr("刷新")}</Button>
            </div>
            <div className="settings-table-scroll">
            <Table
              aria-label={tr("用户列表")}
              removeWrapper
              sortDescriptor={sortDescriptor}
              onSortChange={(d) => {
                setSortDescriptor(nextSort(sortDescriptor, d));
                setPage(1);
              }}
              classNames={HEADER_TABLE_CLASS_NAMES}
            >
              <TableHeader columns={visibleColumns}>
                {(column) => (
                  <TableColumn
                    key={column.key}
                    allowsSorting={column.sortable}
                    className={`${HEADER_COLUMN_CLASS} ${sortDescriptor?.column === column.key ? '!bg-default-200 dark:!bg-[#2a2a2a]' : ''}`}
                  >
                    <div className="flex items-center justify-between gap-2.5">
                      <span>{column.label}</span>
                      {(column.sortable || column.filter) && (
                        <span className="inline-flex items-center gap-1.5">
                          {column.sortable && <SortCarets direction={sortDescriptor?.column === column.key ? sortDescriptor.direction : undefined} />}
                          {column.filter && renderHeaderFilter(column)}
                        </span>
                      )}
                    </div>
                  </TableColumn>
                )}
              </TableHeader>
              <TableBody
                items={loading ? [] : pagedUsers}
                emptyContent={<EmptyState loading={loading} />}
              >
                {(user) => (
                  <TableRow key={user.id}>
                    {(columnKey) => <TableCell className={sortDescriptor?.column === columnKey ? 'bg-default-100 dark:bg-[#212121]' : undefined}>{renderUserCell(user, String(columnKey))}</TableCell>}
                  </TableRow>
                )}
              </TableBody>
            </Table>
            </div>
            <TablePagination
              className="pt-0.5 pb-4"
              total={sortedUsers.length}
              page={page}
              pageSize={pageSize}
              onPageChange={setPage}
              onPageSizeChange={(size) => { setPageSize(size); setPage(1); }}
            />
          </CardBody>
        </Card>

        {/* 搜索用户模态框：输入时实时按用户名/昵称/UID 过滤列表 */}
        <RuleSearchModal
          isOpen={searchModalOpen}
          onOpenChange={setSearchModalOpen}
          title={tr("搜索用户规则")}
          filters={ruleFilters}
          deviceGroups={ruleSearchGroups}
          loading={ruleSearchLoading}
          onConfirm={applyRuleSearch}
        />


      <AddUserDialog isOpen={addUser.isOpen} onClose={addUser.onClose} onCreated={() => loadUsers(false)} />

      {/* 编辑用户 */}
      <Modal
        isOpen={isUserModalOpen}
        onClose={onUserModalClose}
        classNames={USER_DIALOG_CLASSES}
        scrollBehavior="outside"
        backdrop="opaque"
        placement="center"
        hideCloseButton
      >
        <ModalContent onKeyDownCapture={saveShortcut(handleSubmitUser, userFormLoading || invalidExpiry)}>
          <ModalHeader>
            <h2 className="text-base font-semibold">
              {tr("编辑用户 {0} (UID={1})", userForm.name || userForm.user, userForm.id)}
            </h2>
          </ModalHeader>
          <ModalBody className="dialog-form user-account-form py-0">
            <div className="flex flex-col gap-4">
              <div className="flex items-center justify-between">
                <FieldLabel tip={tr("封禁后该用户无法登录与使用转发功能")}>{tr("封禁")}</FieldLabel>
                <Switch
                  classNames={ACCOUNT_SWITCH_CLASSES}
                  size="sm"
                  aria-label={tr("封禁")}
                  isSelected={userForm.status === 0}
                  onValueChange={(checked) => setUserForm(prev => ({ ...prev, status: checked ? 0 : 1 }))}
                />
              </div>

              <div>
                <div className="flex items-center justify-between">
                  <FieldLabel tip={tr("开启后该账号可以进入后台，拥有和其他管理员相同的全部权限，包括查看密钥、修改配置、编辑其他管理员。开启后可以再打开演示模式，成为只读的演示管理员。开启后需要重新登录；取消后旧登录立即失效，演示模式也一起关闭。不能取消自己的管理员权限，至少要保留一名可用的管理员")}>{tr("管理员")}</FieldLabel>
                  <Switch
                    classNames={ACCOUNT_SWITCH_CLASSES}
                    size="sm"
                    aria-label={tr("管理员")}
                    isSelected={userForm.admin === true}
                    onValueChange={(checked) => setUserForm(prev => ({ ...prev, admin: checked, demoMode: checked ? prev.demoMode : 0 }))}
                  />
                </div>
                <Collapse isOpen={userForm.admin === true}>
                  <div className="flex items-center justify-between pt-4">
                    <FieldLabel tip={tr("开启后该账号是演示管理员：能看到完整后台，但只读，修改时提示禁止编辑，密钥、IP、用户名等敏感信息会被隐藏，可在演示权限分配里开放部分配置。需要重新登录才生效。注意：关闭演示模式时如果管理员开关开着，该账号会成为拥有全部权限的真管理员")}>{tr("演示模式")}</FieldLabel>
                    <Switch
                      classNames={ACCOUNT_SWITCH_CLASSES}
                      size="sm"
                      aria-label={tr("演示模式")}
                      isSelected={userForm.demoMode === 1}
                      onValueChange={(checked) => setUserForm(prev => ({ ...prev, demoMode: checked ? 1 : 0 }))}
                    />
                  </div>
                </Collapse>
              </div>

              <div>
                <FieldLabel>{tr("用户名")}</FieldLabel>
                <Input
                  aria-label={tr("用户名")} aria-required="true" autoComplete="off" variant="bordered"
                  value={userForm.user}
                  onChange={(e) => setUserForm(prev => ({ ...prev, user: e.target.value }))}
                />
              </div>
              <div>
                <FieldLabel>{tr("密码")}</FieldLabel>
                <Input
                  aria-label={tr("密码")} autoComplete="off" variant="bordered" type="password"
                  value={userForm.pwd}
                  onChange={(e) => setUserForm(prev => ({ ...prev, pwd: e.target.value }))}
                  placeholder={tr("留空则不修改密码")}
                />
              </div>

              <div>
                <FieldLabel>{tr("用户组")}</FieldLabel>
                <Select listboxProps={{ emptyContent: <EmptyState compact /> }}
                  aria-label={tr("用户组")} variant="bordered" placeholder={tr("未分组")}
                  selectedKeys={userForm.groupId ? [userForm.groupId.toString()] : []}
                  onSelectionChange={(keys) => {
                    const value = Array.from(keys)[0] as string;
                    setUserForm(prev => ({ ...prev, groupId: value ? Number(value) : null }));
                  }}
                >
                  {userGroups.map(group => (
                    <SelectItem key={group.id.toString()} textValue={groupLabelWithId(group)}>
                      {groupLabelWithId(group)}
                    </SelectItem>
                  ))}
                </Select>
              </div>

              {editingUser && (
                <div>
                  <FieldLabel>{tr("已用流量")}</FieldLabel>
                  <UnitField unit="GiB">
                    <StepNumberInput
                      aria-label={tr("已用流量")} autoComplete="off" variant="bordered"
                      value={usedFlowGiB}
                      onValueChange={setUsedFlowGiB}
                      min="0"
                      step="0.01"
                    />
                  </UnitField>
                </div>
              )}

              <div>
                <FieldLabel tip={tr("0 为无配额，99999 表示不限流量。其他数值按 GiB 计。")}>{tr("可用流量")}</FieldLabel>
                <UnitField unit="GiB">
                  <StepNumberInput
                    aria-label={tr("可用流量")} autoComplete="off" variant="bordered"
                    value={userForm.flow}
                    onValueChange={input => {
                      setUserForm(prev => ({ ...prev, flow: input }));
                    }}
                    onBlur={() => setUserForm(prev => ({ ...prev, flow: Number(prev.flow || 0).toFixed(2) }))}
                    min="0"
                    step="0.01"
                  />
                </UnitField>
              </div>

              <div>
                <FieldLabel tip={tr("留空表示永不过期")}>{tr("过期时间")}</FieldLabel>
                <DateTimePicker
                  ariaLabel={tr("过期时间")}
                  onInvalidChange={setInvalidExpiry}
                  value={userForm.expTime}
                  onChange={(date) => setUserForm(prev => ({ ...prev, expTime: date }))}
                />
              </div>

              <div>
                <FieldLabel tip={tr("留空保存后回填 0，此时可继续添加规则。手动输入 0 表示无配额。")}>{tr("最大规则数")}</FieldLabel>
                <StepNumberInput
                  aria-label={tr("最大规则数")} autoComplete="off" variant="bordered"
                  placeholder="0"
                  value={userForm.num === UNLIMITED_QUOTA ? '0' : userForm.num?.toString() ?? ''}
                  onValueChange={input => {
                    const value = input === '' ? null : Math.min(Math.max(Number(input) || 0, 0), UNLIMITED_QUOTA);
                    setUserForm(prev => ({ ...prev, num: value }));
                  }}
                  min="0"
                  max="99999"
                />
              </div>

              <div>
                <FieldLabel>{tr("钱包余额")}</FieldLabel>
                <UnitField unit={tr("元")}>
                  <StepNumberInput
                    aria-label={tr("钱包余额")} autoComplete="off" variant="bordered"
                    min="-99999999.99"
                    max="99999999.99"
                    step="0.01"
                    classNames={{ inputWrapper: "rounded-r-none" }}
                    value={(userForm.walletBalance ?? 0).toString()}
                    onValueChange={input => setUserForm(prev => ({ ...prev, walletBalance: parseFloat(input) || 0 }))}
                  />
                </UnitField>
              </div>

              <div>
                <FieldLabel>{tr("备注（仅管理员可见）")}</FieldLabel>
                <textarea
                  aria-label={tr("备注")} autoComplete="off" rows={2} maxLength={500}
                  className="block h-[54px] min-h-8 w-full resize-y overflow-auto rounded-md border border-default-300 bg-content1 px-3 py-[5px] text-sm text-foreground focus:border-primary dark:bg-[#141414]"
                  value={userForm.remark ?? ''}
                  onChange={(e) => setUserForm(prev => ({ ...prev, remark: e.target.value }))}
                />
              </div>

              <SettingsDisclosure title={tr("套餐设置")} isOpen={packageSettingsOpen} onOpenChange={setPackageSettingsOpen}>
                {packageSettings}
              </SettingsDisclosure>
            </div>
          </ModalBody>
          <ModalFooter>
            <Button size="sm" variant="bordered" className="dialog-btn" onPress={onUserModalClose}>
              {tr("取消")}
            </Button>
            <Button size="sm"
              color="primary" className="dialog-btn"
              isDisabled={invalidExpiry}
              aria-keyshortcuts="Control+S Meta+S" onPress={handleSubmitUser}
              isLoading={userFormLoading}
            >
              {tr("保存")}
            </Button>
          </ModalFooter>
        </ModalContent>
      </Modal>

      {/* 隧道权限管理模态框 */}
      <UserPermissionDialog
        title={tr("隧道权限管理")}
        user={currentUser}
        isOpen={isTunnelModalOpen}
        onClose={onTunnelModalClose}
      >
        <div>
          <FieldLabel tip={tr("选择隧道后点击分配权限，分配成功后立即生效")}>{tr("分配新权限")}</FieldLabel>
          <div className="flex items-center gap-2 pt-1">
            <Select
              aria-label={tr("分配新权限")}
              placeholder={tr("选择隧道")}
              size="sm"
              variant="bordered"
              className="min-w-0 flex-1"
              listboxProps={{ emptyContent: <EmptyState compact text={tr("暂无可分配隧道")} /> }}
              selectedKeys={tunnelForm.tunnelId ? [tunnelForm.tunnelId.toString()] : []}
              onSelectionChange={(keys) => {
                const value = Array.from(keys)[0] as string;
                setTunnelForm({ tunnelId: Number(value) || null });
              }}
            >
              {availableTunnels.map(tunnel => (
                <SelectItem key={tunnel.id.toString()} textValue={tunnel.name}>
                  {tunnel.name}
                </SelectItem>
              ))}
            </Select>
            <Button
              size="sm"
              color="primary"
              className="dialog-btn shrink-0 rounded-md"
              onPress={handleAssignTunnel}
              isDisabled={!tunnelForm.tunnelId || tunnelListLoading}
              isLoading={assignLoading}
            >
              {tr("分配权限")}
            </Button>
          </div>
        </div>
        <div className="management-page min-w-0">
          <FieldLabel tip={tr("可启用或禁用权限、重置隧道流量或删除权限。重新启用后，已暂停的规则需在转发管理中手动启动")}>{tr("已有权限")}</FieldLabel>
          <div className="settings-table-scroll tunnel-permissions mt-1">
            <Table removeWrapper aria-label={tr("用户隧道权限列表")} classNames={{
              ...HEADER_TABLE_CLASS_NAMES,
              table: "table-fixed !min-w-0",
            }}>
              <TableHeader>
                <TableColumn>{tr("隧道名称")}</TableColumn>
                <TableColumn className="w-[90px]">{tr("已用流量")}</TableColumn>
                <TableColumn className="w-[60px]">{tr("状态")}</TableColumn>
                <TableColumn className="w-32">{tr("操作")}</TableColumn>
              </TableHeader>
              <TableBody
                items={tunnelListLoading ? [] : userTunnels}
                emptyContent={<EmptyState loading={tunnelListLoading} text={tr("暂无隧道权限")} />}
              >
                {(userTunnel) => {
                  const flow = formatFlow(calculateTunnelUsedFlow(userTunnel));
                  const status = userTunnel.status !== 1 ? <span className={STATUS_TEXT_CLASS.danger}>{tr("禁用")}</span>
                    : userTunnel.unsynced ? <span className="text-default-500">{tr("未同步")}</span>
                    : <span className={STATUS_TEXT_CLASS.success}>{tr("正常")}</span>;
                  return (
                    <TableRow key={userTunnel.id}>
                      <TableCell>
                        <TunnelName name={userTunnel.tunnelName} />
                        <span className="tunnel-summary mt-1 flex-wrap gap-x-2 text-xs text-default-500">
                          <span>{tr("已用")} {flow}</span>
                          {status}
                        </span>
                      </TableCell>
                      <TableCell className="tabular-nums"><span className="whitespace-normal">{flow}</span></TableCell>
                      <TableCell>{status}</TableCell>
                      <TableCell>
                        <div className={USER_ROW_ACTIONS}>
                          <TipButton isIconOnly size="sm" variant="bordered" title={userTunnel.status === 1 ? tr("禁用") : tr("启用")} onPress={() => handleToggleTunnelStatus(userTunnel)}>
                            {userTunnel.status === 1 ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
                          </TipButton>
                          <TipButton isIconOnly size="sm" variant="bordered" title={tr("重置隧道流量")} onPress={() => handleResetTunnelFlow(userTunnel)}>
                            <FireOutlined />
                          </TipButton>
                          <TipButton isIconOnly size="sm" variant="bordered" title={tr("删除隧道权限")} onPress={() => handleRemoveTunnel(userTunnel)}>
                            <DeleteIcon />
                          </TipButton>
                        </div>
                      </TableCell>
                    </TableRow>
                  );
                }}
              </TableBody>
            </Table>
          </div>
        </div>
      </UserPermissionDialog>

      <ConfirmDialog
        isOpen={cleanupTarget !== null}
        onOpenChange={(open) => { if (!open) setCleanupTarget(null); }}
        title={cleanupTarget === 'users' ? tr("清理无效用户") : tr("清理无效规则")}
        message={(
          <>
            <p>
              {cleanupTarget === 'users'
                ? tr("用户组与余额均为 0 的用户，即从未付费的用户，将被删除，且不可恢复。同时这些用户的规则、单端设备等将被删除。绑定了套餐或有已支付订单的用户，以及管理员，不会被清理。")
                : tr("清理用户或入口或出口已被删除的规则。")}
            </p>
            {cleanupItems.length === 0 ? (
              <p className="font-semibold">{cleanupTarget === 'users' ? tr("没有发现需要清理的用户。") : tr("没有发现需要清理的规则。")}</p>
            ) : (
              <div>
                <p className="font-semibold">{tr("将清理 {0} {1}：", cleanupItems.length, cleanupTarget === 'users' ? tr("个用户", cleanupItems.length) : tr("条规则", cleanupItems.length))}</p>
                <p className="mt-1 max-h-32 overflow-y-auto break-words text-default-600">{cleanupItems.join(tr("、"))}</p>
              </div>
            )}
          </>
        )}
        confirmDisabled={cleanupItems.length === 0}
        loading={cleanupLoading}
        onConfirm={handleConfirmCleanup}
      />

      <UserPermissionDialog
        title={tr("权限分配")}
        user={menuPermissionUser}
        isOpen={isMenuPermissionOpen}
        onClose={onMenuPermissionClose}
        onSave={handleSaveMenuPermission}
        saving={menuPermissionSaving}
      >
          <div>
            <FieldLabel tip={tr("取消勾选后，该账号看不到对应页面，也不能调用相关接口；主页和个人中心所有账号都能用。受限管理员不能操作管理员账号，也不能分配权限。修改立即生效，页面刷新后菜单更新")}>{tr("可使用的页面")}</FieldLabel>
            <div className="grid grid-cols-2 gap-2 pt-1">
              {menuPermissionOptions.map(option => (
                <Checkbox
                  key={option.code}
                  size="sm"
                  isSelected={menuPermissionSelected.includes(option.code)}
                  onValueChange={(checked) => setMenuPermissionSelected(prev => checked ? [...prev, option.code] : prev.filter(code => code !== option.code))}
                >
                  {tr(option.label)}
                </Checkbox>
              ))}
            </div>
          </div>
      </UserPermissionDialog>

      <UserPermissionDialog
        title={tr("演示权限分配")}
        user={permissionUser}
        isOpen={isPermissionOpen}
        onClose={onPermissionClose}
        onSave={handleSavePermission}
        saving={permissionBusy}
      >
          <div>
            <FieldLabel tip={tr("勾选后该演示账号可以修改对应区域。默认都不勾选，对应功能未开启的区域不显示。无论勾选哪些：密钥和影响注册、登录的设置不能改，不能提权、不能碰管理员账号、不能改密码和余额，打码内容不会写回")}>{tr("可编辑区域")}</FieldLabel>
            <div className="grid grid-cols-2 gap-2 pt-1">
              {permissionOptions.map(option => (
                <Checkbox
                  key={option.code}
                  size="sm"
                  isSelected={permissionAreas.includes(option.code)}
                  onValueChange={(checked) => setPermissionAreas(prev => checked ? [...prev, option.code] : prev.filter(code => code !== option.code))}
                >
                  {tr(option.label)}
                </Checkbox>
              ))}
            </div>
            {visiblePermissionAreas.some(code => ['package', 'redeemCode', 'inviteCode', 'order'].includes(code)) && (
              <p className="pt-2 text-xs text-warning-600">
                {tr("套餐内容、兑换码、邀请码、订单的改动会影响真实用户和资金，定时恢复只能还原数据，已经发生的后果撤销不了：恢复前可能有用户按演示账号改的价格下单，访客也可以自定义兑换码和邀请码，再用普通账号兑换余额或注册。公开给访客的账号不建议勾选。")}
              </p>
            )}
            {visiblePermissionAreas.some(code => ['node', 'tunnel', 'forward', 'forwardGroup', 'deviceGroup', 'speedLimit', 'user'].includes(code)) && (
              <p className="pt-2 text-xs text-danger">
                {tr("节点、隧道、转发规则、转发分组、设备、限速规则、用户的改动会立即影响线上流量：访客可以把真实用户的流量转到任意地址，也可以删除规则或节点造成断线。恢复时会重新下发配置，但节点离线或下发失败时可能和面板不一致。只适合没有真实业务的演示环境，公开给访客的账号不要勾选。")}
              </p>
            )}
          </div>
          <div>
            <div className="flex items-center justify-between">
              <FieldLabel tip={tr("开启后每天到这个时刻（按面板服务器时间）撤销该账号的改动，时刻之后才发生的改动等到第二天；期间被真管理员改过的内容不会被覆盖")}>{tr("每日自动恢复")}</FieldLabel>
              <Switch
                size="sm"
                aria-label={tr("每日自动恢复")}
                isSelected={permissionRestoreTime !== null}
                onValueChange={(checked) => setPermissionRestoreTime(checked ? '00:00' : null)}
              />
            </div>
            <Collapse isOpen={permissionRestoreTime !== null}>
              <div className="pt-2">
                <TimeWheelPicker
                  ariaLabel={tr("恢复时刻")}
                  value={permissionRestoreTime ?? '00:00'}
                  onChange={value => setPermissionRestoreTime(current => current === null ? null : value)}
                />
              </div>
            </Collapse>
          </div>
          <div className="text-sm text-default-600">
            <p>{tr("待恢复的改动：")}{permissionPending} {tr("项", permissionPending)}</p>
            {permissionPending > 0 && <p>{tr("下次恢复时间：")}{permissionNextTime ? new Date(permissionNextTime).toLocaleString(locale) : tr("不自动恢复")}</p>}
          </div>
          <div className="flex flex-wrap gap-2">
            <Button size="sm" variant="bordered" isDisabled={permissionPending === 0 || permissionBusy} onPress={() => handlePermissionAction('restore')}>{tr("立即恢复")}</Button>
            <Button size="sm" variant="bordered" isDisabled={permissionPending === 0 || permissionBusy} onPress={() => handlePermissionAction('commit')} title={tr("保留现在的内容作为初始配置，已有改动不再恢复")}>{tr("设为初始配置")}</Button>
          </div>
      </UserPermissionDialog>

      {/* 编辑用户套餐：与其它对话框一致的紧凑样式；「更新限速」把套餐限速重新下发到该用户运行中的规则 */}
      <Modal isOpen={isPackageModalOpen} onClose={onPackageModalClose} backdrop="opaque" scrollBehavior="outside" placement="center" hideCloseButton classNames={USER_DIALOG_CLASSES}>
        <ModalContent onKeyDownCapture={saveShortcut(handleSavePackage, packageSaving)}>
          <ModalHeader>{tr("编辑用户套餐")}{packageTarget ? ` ${packageTarget.name || packageTarget.user} (UID=${packageTarget.id})` : ''}</ModalHeader>
          <ModalBody className="py-0">
            <div className="dialog-form flex flex-col gap-4">
              <Select
                listboxProps={{ emptyContent: <EmptyState compact /> }}
                labelPlacement="outside-top" size="sm" label={tr("套餐")} variant="bordered"
                selectedKeys={packageSelection ? [packageSelection] : []}
                onSelectionChange={(keys) => {
                  const value = Array.from(keys)[0] as string;
                  if (value) setPackageSelection(value);
                }}
              >
                {assignablePlans.map(plan => (
                  <SelectItem key={plan.id.toString()} textValue={`${plan.name} (#${plan.id})`}>{plan.name} (#{plan.id})</SelectItem>
                ))}
              </Select>
              <div className="flex flex-col gap-3 pt-1">
                <Checkbox size="sm" isSelected={applyFlow} onValueChange={setApplyFlow}>{tr("更新流量")}</Checkbox>
                <Checkbox size="sm" isSelected={applyGroup} onValueChange={setApplyGroup}>{tr("更新用户组")}</Checkbox>
                <div>
                  <Checkbox size="sm" isSelected={applyRules} onValueChange={setApplyRules}>{tr("更新最大规则数")}</Checkbox>
                  <Collapse isOpen={currentPackageSelected}>
                    <div className="pt-3">
                      <Checkbox size="sm" isSelected={applyLimits} onValueChange={setApplyLimits}>{tr("重新下发当前套餐限速")}</Checkbox>
                    </div>
                  </Collapse>
                  <Collapse isOpen={packageSelection !== '' && !currentPackageSelected}>
                    <p className="pt-3 text-xs text-default-500">{tr("更换套餐后会自动下发新套餐的限速。")}</p>
                  </Collapse>
                </div>
                <Checkbox size="sm" isSelected={applyExpire} onValueChange={setApplyExpire}>{tr("更新到期时间")}</Checkbox>
              </div>
            </div>
          </ModalBody>
          <ModalFooter>
            <Button size="sm" variant="bordered" className="dialog-btn" onPress={onPackageModalClose}>{tr("取消")}</Button>
            <Button size="sm" color="primary" className="dialog-btn" aria-keyshortcuts="Control+S Meta+S" onPress={handleSavePackage} isLoading={packageSaving}>{tr("保存")}</Button>
          </ModalFooter>
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={isDeleteModalOpen}
        onOpenChange={(open) => !open && onDeleteModalClose()}
        title={tr("删除用户")}
        message={<>{tr("你确定要删除用户")} {userToDelete?.user} (#{userToDelete?.id}{tr(") 吗？")}</>}
        confirmText={tr("确定")}
        onConfirm={handleConfirmDelete}
      />

      {/* 删除隧道权限确认对话框 */}
      <ConfirmDialog
        isOpen={isDeleteTunnelModalOpen}
        onOpenChange={(open) => !open && onDeleteTunnelModalClose()}
        title={tr("删除隧道权限")}
        message={tr("你确定要删除用户 {0} 对隧道 {1} 的权限吗？", currentUser?.user, tunnelToDelete?.tunnelName)}
        confirmText={tr("确定")}
        onConfirm={handleConfirmRemoveTunnel}
      />

      <ConfirmDialog
        title={tr("重置账号流量")}
        isOpen={isResetFlowModalOpen}
        onOpenChange={(open) => { if (!open) onResetFlowModalClose(); }}
        message={<>{tr("你确定要重置用户")} <strong>{userToReset?.user}</strong>{tr("的账号已用流量吗？")}</>}
        onConfirm={handleConfirmResetFlow}
        loading={resetFlowLoading}
      />
      <ConfirmDialog
        title={tr("重置隧道流量")}
        isOpen={isResetTunnelFlowModalOpen}
        onOpenChange={(open) => { if (!open) onResetTunnelFlowModalClose(); }}
        message={<>{tr("你确定要重置用户")} <strong>{currentUser?.user}</strong> {tr("在隧道")} <strong>{tunnelToReset?.tunnelName}</strong>{tr("的已用流量吗？")}</>}
        onConfirm={handleConfirmResetTunnelFlow}
        loading={resetTunnelFlowLoading}
      />
      </div>
    
  );
} 
