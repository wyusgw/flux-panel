import { locale, tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { DragGripIcon, RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { TipButton } from "@/components/tip-button";
import { RuleSearchModal, EMPTY_RULE_SEARCH, countRuleSearch, matchRuleSearch } from "@/components/rule-search-modal";
import { Collapse } from "@/components/collapse";
import { SyncOutlined, QuestionCircleOutlined, BarChartOutlined, CheckSquareOutlined, CopyOutlined, DeleteOutlined, EditOutlined, ExclamationCircleFilled, FileAddOutlined, FilterFilled, FireOutlined, FolderAddOutlined, InfoCircleOutlined, PauseCircleOutlined, PlayCircleOutlined, SearchOutlined, SettingOutlined, SwapOutlined, RightOutlined, EditFilled } from "@/components/ant-icons";
import { useState, useEffect, useId, useLayoutEffect, useRef } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Textarea } from "@heroui/input";
import { Tooltip } from "@heroui/tooltip";
import { Select, SelectItem } from "@/components/select";
import { Modal, ModalContent, ModalHeader, NoticeHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { TableHeader, TableColumn, TableBody, TableRow, TableCell } from "@heroui/table";
import type { SortDescriptor } from "@heroui/table";
import { TablePagination } from "@/components/table-pagination";
import { FieldLabel, UnitField } from "@/components/form-field";
import { Chip } from "@heroui/chip";
import { Popover, PopoverTrigger, PopoverContent } from "@heroui/popover";
import { Checkbox, CheckboxGroup } from "@heroui/checkbox";
import toast from 'react-hot-toast';
import { copyText } from '@/utils/clipboard';
import { formatFlow } from '@/utils/format-flow';
import { EmptyState } from "@/components/empty-state";
import { JsonEditor } from "@/components/json-editor";
import { TerminalBox, TERM_TEXT, TERM_ERR } from "@/components/terminal-box";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { showApiFailure } from "@/components/error-dialog";
import { nextSort, SortableHeader } from "@/components/table-sort";
import { ToastWarningIcon } from "@/components/toast-icons";
import { HelpTooltip } from "@/components/help-tooltip";
import { GroupManageDrawer } from "@/components/group-manage-drawer";
import { DiagnosisResultDialog } from "@/components/diagnosis-result-dialog";
import { DiagnosisResultItem, DispatchStats, DiagnosisLeg, DiagnosisPanelFeedback } from "@/components/tcp-ping-diagnosis";

import {
  checkForwardCreateAccess,
  createForward,
  getForwardList,
  updateForward,
  updateForwardOrder,
  deleteForward,
  forceDeleteForward,
  clearForwardFlow,
  userTunnel,
  pauseForwardService,
  resumeForwardService,
  diagnoseForward,
  getForwardGroupList,
  createForwardGroup,
  updateForwardGroup,
  deleteForwardGroup,
  getDeviceGroupList,
  getUserPackageInfo,
  getAllUsers,
  getForwardDailyFlow
} from "@/api";
import { JwtUtil } from "@/utils/jwt";
import { isAdmin } from "@/utils/auth";
import { isTimeConfigured, formatExpiryTime } from "@/utils/time";

// ========== 图标（转发规则页专用的一批简单线性小图标） ==========
const IconSearch = () => <SearchOutlined />;
const IconStats = () => <BarChartOutlined />;
const IconFilter = () => <FilterFilled />;
const IconGroup = () => <FolderAddOutlined />;
const IconAddSingle = () => <FileAddOutlined />;
const IconImport = () => <FileAddOutlined />;
const IconExport = () => <CopyOutlined />;
const IconToggle = () => <CheckSquareOutlined />;
const IconFlow = () => <FireOutlined />;
const IconPause = () => <PauseCircleOutlined />;
const IconPlay = () => <PlayCircleOutlined />;
const IconDelete = () => <DeleteOutlined />;
const IconEdit = () => <EditOutlined />;
const IconHelp = () => <QuestionCircleOutlined />;
const IconCopy = () => <CopyOutlined />;

function isBracketedIpv6Target(address: string): boolean {
  const match = /^\[([0-9a-f:.]+)\]:\d+$/i.exec(address);
  if (!match) return false;

  try {
    new URL(`http://[${match[1]}]`);
    return true;
  } catch {
    return false;
  }
}

// 右侧浮动工具列上的一个图示按钮：图示 + 文字标签
const RailButton = ({ icon, label, onPress, disabled }: { icon: React.ReactNode; label: string; onPress: () => void; disabled?: boolean }) => (
  <button
    type="button"
    disabled={disabled}
    onClick={onPress}
    className="rail-btn"
  >
    {icon}
    <span>{label}</span>
  </button>
);

const clampRailPosition = (rail: HTMLElement, x: number, y: number) => {
  const minX = 288 + 4; // 侧栏宽度与边距
  const maxX = Math.max(minX, window.innerWidth - rail.offsetWidth - 4);
  const maxY = Math.max(4, window.innerHeight - rail.offsetHeight - 4);
  return { x: Math.min(Math.max(minX, x), maxX), y: Math.min(Math.max(4, y), maxY) };
};

interface Forward {
  id: number;
  name: string;
  tunnelId: number;
  tunnelName: string;
  inIp: string;
  inPort: number;
  remoteAddr: string;
  interfaceName?: string;
  strategy: string;
  weights?: string;
  status: number;
  syncPending?: boolean;
  syncStage?: 'queued' | 'syncing' | 'retry' | 'exhausted' | null;
  inFlow: number;
  outFlow: number;
  serviceRunning: boolean;
  createdTime: string;
  updatedTime?: number;
  userName?: string;
  userId?: number;
  inx?: number;
  groupId?: number | null;
  acceptProxyProtocol?: number;
  sendProxyProtocol?: number;
  ipLimit?: number;
  connLimit?: number;
  speedLimit?: number;
  inDeviceGroupId?: number | null;
  outDeviceGroupId?: number | null;
}

interface Tunnel {
  id: number;
  name: string;
  inNodePortSta?: number;
  inNodePortEnd?: number;
}

interface ForwardForm {
  id?: number;
  userId?: number;
  name: string;
  tunnelId: number | null;
  inPort: number | null;
  remoteAddr: string;
  interfaceName?: string;
  strategy: string;
  // 各目标地址的权重（逗号分隔，与地址按顺序对应），仅轮询、随机策略使用；空表示不加权
  weights: string;
  groupId?: number | null;
  acceptProxyProtocol: number;
  sendProxyProtocol: number;
  ipLimit: number;
  connLimit: number;
  speedLimit: number;
  inDeviceGroupId?: number | null;
  outDeviceGroupId?: number | null;
}

interface ForwardGroup {
  id: number;
  name: string;
  ruleCount: number;
  userId: number;
}

interface DeviceGroupOption {
  id: number;
  name: string;
  nodeName?: string | null;
  ratio?: number;
  direction?: 'inbound' | 'outbound' | 'monitor' | 'both' | 'chain';
  node?: { status?: number };
  /** 链式出口的各跳（只有链式出口有），targetNodeStatus 是该跳设备的在线状态 */
  chainHops?: { targetNodeStatus?: number | null }[];
  ownerUserId?: number | null;
  allowedOutGroupIds?: string | null;
  allowedInGroupIds?: string | null;
  directForwardMode?: number;
}

const MAX_RULE_NAME_LENGTH = 50;
const COPY_NAME_SUFFIX = tr(' - 副本');

const ruleNameError = (name: string): string | undefined => {
  if (!name) return tr("请输入转发规则名称");
  if (name.length < 2 || name.length > MAX_RULE_NAME_LENGTH) {
    return tr("转发名称长度应在2-{0}个字符之间", MAX_RULE_NAME_LENGTH);
  }
};

const copyRuleName = (name: string): string => {
  // 截断时保留完整的 Unicode 码点。
  const prefix = name.trim().slice(0, MAX_RULE_NAME_LENGTH - COPY_NAME_SUFFIX.length)
    .replace(/[\uD800-\uDBFF]$/, '');
  return prefix + COPY_NAME_SUFFIX;
};

// 入口设备组设置了「限制出口」（英文逗号分隔的出口设备组 ID）时，只能选择列表内的出口；为空表示不限制
const isOutAllowedForEntry = (entry: DeviceGroupOption | undefined, outId: number): boolean => {
  const allowed = (entry?.allowedOutGroupIds || '').split(',').map(s => s.trim()).filter(Boolean);
  return allowed.length === 0 || allowed.includes(String(outId));
};

// 出口设备组设置了「限制入口」时，只有列表内的入口才能选到它；为空表示不限制
const isInAllowedForExit = (exit: DeviceGroupOption | undefined, inId: number): boolean => {
  const allowed = (exit?.allowedInGroupIds || '').split(',').map(s => s.trim()).filter(Boolean);
  return allowed.length === 0 || allowed.includes(String(inId));
};

// 入口的直接转发策略：0-禁止（必须选出口），1-可选（默认），2-强制（不能选出口）
const getDirectMode = (entry?: DeviceGroupOption): number => entry?.directForwardMode ?? 1;

// 入口与出口的搭配是否同时满足两边的限制
const isPairAllowed = (entry: DeviceGroupOption | undefined, exit: DeviceGroupOption | undefined): boolean =>
  !!entry && !!exit && isOutAllowedForEntry(entry, exit.id) && isInAllowedForExit(exit, entry.id);

// 链式出口没有自己的设备：配置了至少一跳、且每一跳的设备都在线才算在线
const isDeviceGroupOnline = (group?: DeviceGroupOption) => {
  if (group?.direction === 'chain') return !!group.chainHops?.length && group.chainHops.every(hop => hop.targetNodeStatus === 1);
  return !!group?.nodeName && group.node?.status === 1;
};

// 可以作为出口的设备组：出口、入口＋出口、链式出口
const isExitGroup = (group: DeviceGroupOption) => group.direction === 'outbound' || group.direction === 'both' || group.direction === 'chain';

// 表格里入口/出口设备的状态标签：没有绑定设备显示「无设备」，绑定了则按设备当前是否在线显示「在线」或「离线」
const deviceStatusTag = (group: DeviceGroupOption) => {
  if (group.direction === 'chain' ? !group.chainHops?.length : !group.nodeName) return { text: tr("无设备"), color: 'danger' as const };
  return isDeviceGroupOnline(group) ? { text: tr("在线"), color: 'success' as const } : { text: tr("离线"), color: 'danger' as const };
};

// 规则列表里的小标签：细边框 + 浅色底（如「无设备」「倍率 0」）
const TAG_STYLES: Record<string, string> = {
  success: 'text-success border-success/40 bg-success/10',
  danger: 'text-danger border-danger/40 bg-danger/10',
  warning: 'text-warning border-warning/40 bg-warning/10',
  primary: 'text-primary border-primary/40 bg-primary/10',
  secondary: 'text-secondary border-secondary/40 bg-secondary/10',
  default: 'text-default-500 border-default-300 bg-default-100',
};
const RuleTag = ({ color = 'default', children }: { color?: string; children: React.ReactNode }) => (
  <span className={`inline-flex items-center h-5 px-1.5 rounded border text-xs leading-none whitespace-nowrap ${TAG_STYLES[color] || TAG_STYLES.default}`}>{children}</span>
);

// 状态列悬停提示的「最近更新」时间：YYYY-MM-DD HH:mm:ss + 时区（东八区显示 CST，其它显示 UTC±N）
const formatUpdateTime = (value?: number | string | null): string => {
  if (value == null || value === '') return '—';
  const d = new Date(typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : value);
  if (Number.isNaN(d.getTime())) return '—';
  const pad = (n: number) => String(n).padStart(2, '0');
  const offset = -d.getTimezoneOffset() / 60;
  const zone = offset === 8 ? 'CST' : `UTC${offset >= 0 ? '+' : ''}${offset}`;
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())} ${zone}`;
};

// 状态列直接显示彩色文字
const STATUS_TEXT_STYLES: Record<string, string> = {
  primary: 'text-primary',
  success: 'text-success',
  warning: 'text-warning',
  danger: 'text-danger',
  default: 'text-foreground',
};

interface AddressItem {
  id: number;
  address: string;
  copying: boolean;
}

interface DiagnosisResult {
  forwardId?: number;
  forwardName: string;
  timestamp: number;
  dispatchStats?: DispatchStats;
  results: DiagnosisResultItem[];
}

export default function ForwardPage({ isManagePage = false }: { isManagePage?: boolean }) {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  // 本组件同时挂载在两个独立路由下：/forward 是每个用户自己的"我的转发规则"，
  // /userforward 是管理员从"用户管理"页点击"管理转发规则"进入的专属页面，带 ?userId=&userName=，
  // 用来代该用户查看/新增/编辑/删除转发规则。只有落在 /userforward 这个专属页面时才会进入代管模式，
  // 避免 /forward 这个所有人都能访问的自助页面因为 URL 上恰好带了同名参数就被误切换
  const impersonateUserId = isManagePage && isAdmin() && searchParams.get('userId') ? Number(searchParams.get('userId')) : null;
  const impersonateUserName = searchParams.get('userName') || '';
  const isImpersonating = impersonateUserId !== null;
  // 当前页面实际归属哪个用户：代管模式下是目标用户，否则是自己；转发规则和分组的过滤、
  // 归属统一用这一个值，避免代管模式下有的地方过滤对了、有的地方漏改还是按自己过滤
  const scopeUserId = isImpersonating ? impersonateUserId : JwtUtil.getUserIdFromToken();

  const [loading, setLoading] = useState(true);
  const [manualRefreshing, setManualRefreshing] = useState(false);
  const [forwards, setForwards] = useState<Forward[]>([]);
  const [tunnels, setTunnels] = useState<Tunnel[]>([]);
  
  // 检测是否为移动端
  const [isMobile, setIsMobile] = useState(false);
  
  useEffect(() => {
    const checkMobile = () => {
      setIsMobile(window.innerWidth < 768);
    };
    
    checkMobile();
    window.addEventListener('resize', checkMobile);
    
    return () => window.removeEventListener('resize', checkMobile);
  }, []);
  
  // 表格多选（用于右侧工具列的批量操作）
  const [selectedKeys, setSelectedKeys] = useState<any>(new Set([]));

  // 规则列表变化（删除、刷新）后，把勾选里已经不存在的规则去掉；列表空了时清掉「全选」，
  // 否则删光规则后表头的全选框仍显示为勾选
  useEffect(() => {
    setSelectedKeys((prev: any) => {
      if (prev === 'all') return forwards.length === 0 ? new Set([]) : prev;
      const existing = new Set(forwards.map(f => String(f.id)));
      const next = new Set(Array.from(prev as Set<any>).filter(key => existing.has(String(key))));
      return next.size === (prev as Set<any>).size ? prev : next;
    });
  }, [forwards]);
  // 表格列排序（未点击表头时保持规则原有的自定义顺序）与分页
  const [sortDescriptor, setSortDescriptor] = useState<SortDescriptor | undefined>(undefined);
  const [page, setPage] = useState(1);
  // 状态列筛选：空数组表示不过滤（显示全部状态），否则只显示选中状态的规则
  const [statusFilter, setStatusFilter] = useState<string[]>([]);
  const [pageSize, setPageSize] = useState(10);
  const [batchBusy, setBatchBusy] = useState(false);

  // 右侧浮动工具列：可拖动到任意位置，位置记住在本地，下次打开还在原地；
  // 平时收起为一个小圆点，点击（非拖动）展开为完整工具条，再点击一次收起
  const railRef = useRef<HTMLDivElement | null>(null);
  const railDragRef = useRef<{ pointerId: number; startX: number; startY: number; originX: number; originY: number; moved: boolean } | null>(null);
  const [railExpanded, setRailExpanded] = useState(true);
  const railPanelId = useId();
  const [railPos, setRailPos] = useState<{ x: number; y: number } | null>(() => {
    try {
      const saved = localStorage.getItem('forward-rail-pos');
      return saved ? JSON.parse(saved) : null;
    } catch {
      return null;
    }
  });

  const handleRailDragStart = (event: React.PointerEvent<HTMLButtonElement>) => {
    if (!event.isPrimary || event.button !== 0 || !railRef.current) return;
    const { left, top } = railRef.current.getBoundingClientRect();
    event.currentTarget.setPointerCapture(event.pointerId);
    railDragRef.current = {
      pointerId: event.pointerId, startX: event.clientX, startY: event.clientY,
      originX: left, originY: top, moved: false,
    };
  };

  const handleRailDragMove = (event: React.PointerEvent<HTMLButtonElement>) => {
    const drag = railDragRef.current;
    const rail = railRef.current;
    if (!drag || drag.pointerId !== event.pointerId || !rail) return;
    const dx = event.clientX - drag.startX;
    const dy = event.clientY - drag.startY;
    if (!drag.moved && Math.abs(dx) <= 4 && Math.abs(dy) <= 4) return;
    drag.moved = true;
    setRailPos(clampRailPosition(rail, drag.originX + dx, drag.originY + dy));
  };

  const handleRailDragEnd = (event: React.PointerEvent<HTMLButtonElement>) => {
    const drag = railDragRef.current;
    const rail = railRef.current;
    if (!drag || drag.pointerId !== event.pointerId || !rail) return;
    railDragRef.current = null;
    if (!drag.moved) {
      setRailExpanded(open => !open);
      return;
    }
    const position = clampRailPosition(rail, drag.originX + event.clientX - drag.startX, drag.originY + event.clientY - drag.startY);
    setRailPos(position);
    try { localStorage.setItem('forward-rail-pos', JSON.stringify(position)); } catch {}
  };

  // 展开时按实际卡片高度保持在视口内，同时保留用户拖到的位置作为锚点。
  useLayoutEffect(() => {
    const rail = railRef.current;
    if (!rail || !railPos) return;
    const fit = () => {
      const position = clampRailPosition(rail, railPos.x, railPos.y);
      rail.style.left = `${position.x}px`;
      rail.style.top = `${position.y}px`;
    };
    fit();
    const observer = new ResizeObserver(fit);
    observer.observe(rail, { box: 'border-box' });
    window.addEventListener('resize', fit);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', fit);
    };
  }, [isMobile, railPos]);

  // 搜索规则
  const [searchModalOpen, setSearchModalOpen] = useState(false);
  const [searchFilters, setSearchFilters] = useState(EMPTY_RULE_SEARCH);
  const activeSearchCount = countRuleSearch(searchFilters);

  // 统计数据
  const [statsModalOpen, setStatsModalOpen] = useState(false);
  const [dailyFlowLoading, setDailyFlowLoading] = useState(false);
  const [dailyFlow, setDailyFlow] = useState<{ today: number; yesterday: number } | null>(null);

  const openStats = async () => {
    setStatsModalOpen(true);
    setDailyFlowLoading(true);
    try {
      const res = await getForwardDailyFlow(isImpersonating && impersonateUserId ? impersonateUserId : undefined);
      if (res.code === 0) {
        setDailyFlow({ today: Number(res.data?.todayFlow) || 0, yesterday: Number(res.data?.yesterdayFlow) || 0 });
      } else {
        toast.error(tr(res.msg || "获取统计数据失败"));
      }
    } catch (error) {
      toast.error(tr("获取统计数据失败"));
    } finally {
      setDailyFlowLoading(false);
    }
  };

  // 套餐流量/到期/规则数上限（用于顶部信息条）
  const [summaryReady, setSummaryReady] = useState(false);
  const [hasRuleList, setHasRuleList] = useState(false);
  const [packageInfo, setPackageInfo] = useState<{ flow: number; inFlow: number; outFlow: number; expTime: number | null; num: number } | null>(null);

  // 模态框状态
  const [modalOpen, setModalOpen] = useState(false);
  const draftVersion = useRef(0);
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const advancedPanelId = useId();
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [addressModalOpen, setAddressModalOpen] = useState(false);
  const [diagnosisModalOpen, setDiagnosisModalOpen] = useState(false);
  const diagnosisRequestId = useRef(0);
  useEffect(() => () => { diagnosisRequestId.current++; }, []);
  const [isEdit, setIsEdit] = useState(false);
  const [submitLoading, setSubmitLoading] = useState(false);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [diagnosisLoading, setDiagnosisLoading] = useState(false);
  const [forwardToDelete, setForwardToDelete] = useState<Forward | null>(null);
  const [currentDiagnosisForward, setCurrentDiagnosisForward] = useState<Forward | null>(null);
  const [diagnosisResult, setDiagnosisResult] = useState<DiagnosisResult | null>(null);
  const [addressModalTitle, setAddressModalTitle] = useState('');
  const [addressList, setAddressList] = useState<AddressItem[]>([]);
  
  // 导入相关状态
  const [importModalOpen, setImportModalOpen] = useState(false);
  const [importData, setImportData] = useState('');
  const [importLoading, setImportLoading] = useState(false);
  const [selectedTunnelForImport, setSelectedTunnelForImport] = useState<number | null>(null);
  const [importMode, setImportMode] = useState<'device' | 'tunnel'>('device');
  const [importInGroupId, setImportInGroupId] = useState<number | null>(null);
  const [importOutGroupId, setImportOutGroupId] = useState<number | null>(null);
  // JSON 设置用于提供每行未填写的默认配置。
  const [importJson, setImportJson] = useState('');
  const [importJsonOpen, setImportJsonOpen] = useState(false); // 默认收起
  const importJsonPanelId = useId();
  const [importResults, setImportResults] = useState<Array<{
    line: string;
    success: boolean;
    message: string;
    forwardName?: string;
  }>>([]);
  const importRequests = useRef(new Map<string, string>());
  const completedImportRows = useRef(new Map<string, string>());
  
  // 表单状态
  const [form, setForm] = useState<ForwardForm>({
    name: '',
    tunnelId: null,
    inPort: null,
    remoteAddr: '',
    interfaceName: '',
    strategy: 'fifo',
    weights: '',
    groupId: null,
    acceptProxyProtocol: 0,
    sendProxyProtocol: 0,
    ipLimit: 0,
    connLimit: 0,
    speedLimit: 0
  });

  // 表单验证错误
  const [errors, setErrors] = useState<{[key: string]: string}>({});

  // 入口/出口设备组模式（对齐 demo：转发规则直接选设备组，不需要预先建隧道）
  const [entryMode, setEntryMode] = useState<'device' | 'tunnel'>('device');
  const selectedTunnel = entryMode === 'tunnel' ? tunnels.find(t => t.id === form.tunnelId) : undefined;
  const [deviceGroups, setDeviceGroups] = useState<DeviceGroupOption[]>([]);
  const [createAccess, setCreateAccess] = useState<{
    owner: typeof scopeUserId;
    groups: DeviceGroupOption[] | null;
    message: string;
  } | null>(null);
  const checkingCreateAccess = (modalOpen && !isEdit) || importModalOpen;
  useEffect(() => {
    if (!checkingCreateAccess) return;
    let version = 0;
    const refresh = async () => {
      const request = ++version;
      const res = await checkForwardCreateAccess(impersonateUserId);
      if (request !== version) return;
      const groups = res.code === 0 && Array.isArray(res.data) ? res.data : null;
      const noAssignment = res.code === 403 && ['用户未购买套餐', '用户未分配用户组'].includes(res.msg);
      setCreateAccess({
        owner: scopeUserId,
        groups,
        message: noAssignment ? tr("暂无节点") : (res.code === 0 ? tr("无法读取授权节点列表") : tr(res.msg || "加载授权节点失败"))
      });
    };
    const refreshIfVisible = () => { if (document.visibilityState === 'visible') void refresh(); };
    void refresh();
    document.addEventListener('visibilitychange', refreshIfVisible);
    const timer = window.setInterval(refreshIfVisible, 30000);
    return () => {
      version++;
      document.removeEventListener('visibilitychange', refreshIfVisible);
      window.clearInterval(timer);
    };
  }, [checkingCreateAccess, scopeUserId, impersonateUserId]);

  const access = createAccess?.owner === scopeUserId ? createAccess : null;
  const accessReason = access?.groups != null ? null : access?.message ?? '';
  const showRuleRoute = isEdit || accessReason === null;
  const visibleEntryMode = showRuleRoute || !access ? entryMode : 'device';
  const visibleImportMode = accessReason === null || !access ? importMode : 'device';
  const ruleDeviceGroups = isEdit ? deviceGroups : access?.groups ?? [];
  const importDeviceGroups = access?.groups ?? [];
  const entryGroup = ruleDeviceGroups.find(group => group.id === form.inDeviceGroupId);
  const entryDirectMode = getDirectMode(entryGroup);

  // 加载套餐流量/到期/规则数上限，用于顶部信息条
  const loadPackageInfo = async () => {
    try {
      // 管理员代管用户时，/user/package 返回的是管理员自己的套餐；改从用户列表里取目标用户本人的数据
      // （字段和单位与套餐信息一致：流量上限 GiB、已用上下行字节、到期时间戳、最大规则数）
      let info: any = null;
      if (isImpersonating) {
        const res = await getAllUsers();
        if (res.code === 0) {
          info = (res.data || []).find((u: any) => u.id === impersonateUserId) ?? null;
        }
      } else {
        const res = await getUserPackageInfo();
        if (res.code === 0) {
          info = res.data?.userInfo ?? null;
        }
      }
      if (info) {
        setPackageInfo({
          flow: info.flow ?? 0,
          inFlow: info.inFlow ?? 0,
          outFlow: info.outFlow ?? 0,
          expTime: info.expTime ?? null,
          num: info.num ?? 0
        });
      }
    } catch (error) {
      console.error('获取套餐信息失败:', error);
    }
  };

  // 分组相关状态
  const [forwardGroups, setForwardGroups] = useState<ForwardGroup[]>([]);
  const [activeGroupFilter, setActiveGroupFilter] = useState<number | null>(null); // null=全部, -1=未分组
  const [groupManageModalOpen, setGroupManageModalOpen] = useState(false);
  const [groupNameInput, setGroupNameInput] = useState('');
  const [groupEditingId, setGroupEditingId] = useState<number | null>(null);
  const [groupSubmitLoading, setGroupSubmitLoading] = useState(false);

  useEffect(() => {
    // 首次加载时保留信息条的位置，等数值和分组就绪后一次显示。后续刷新不再隐藏。
    let active = true;
    Promise.all([loadData(), loadForwardGroups(), loadPackageInfo()]).then(() => {
      if (active) setSummaryReady(true);
    });
    return () => { active = false; };
  }, []);

  const loadForwardGroups = async () => {
    try {
      const res = await getForwardGroupList();
      if (res.code === 0) {
        setForwardGroups(res.data || []);
      }
    } catch (error) {
      console.error('获取分组列表失败:', error);
    }
  };

  const handleCreateGroup = async () => {
    if (!groupNameInput.trim()) {
      toast.error(tr("请输入分组名称"));
      return;
    }
    setGroupSubmitLoading(true);
    try {
      const res = groupEditingId
        ? await updateForwardGroup({ id: groupEditingId, name: groupNameInput })
        : await createForwardGroup({ name: groupNameInput, ...(isImpersonating ? { userId: impersonateUserId } : {}) });
      if (res.code === 0) {
        toast.success(groupEditingId ? tr("修改成功") : tr("创建成功"));
        setGroupNameInput('');
        setGroupEditingId(null);
        loadForwardGroups();
      } else {
        toast.error(tr(res.msg || "操作失败"));
      }
    } catch (error) {
      toast.error(tr("操作失败"));
    } finally {
      setGroupSubmitLoading(false);
    }
  };

  const handleEditGroupStart = (group: ForwardGroup) => {
    setGroupEditingId(group.id);
    setGroupNameInput(group.name);
  };

  const handleDeleteGroup = async (group: ForwardGroup) => {
    try {
      const res = await deleteForwardGroup(group.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        if (activeGroupFilter === group.id) {
          setActiveGroupFilter(null);
        }
        loadForwardGroups();
        loadData(false);
      } else {
        toast.error(tr(res.msg || "删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    }
  };

  // 加载所有数据
  const loadData = async (lod = true) => {
    setLoading(lod);
    try {
      // 入口/出口的名称、在线状态来自设备组列表，必须和规则列表一起取回再显示，
      // 否则规则先出来、设备组还没到时入口/出口那两列是空的，要点刷新才补上
      const [forwardsRes, tunnelsRes, deviceGroupsRes] = await Promise.all([
        getForwardList(),
        userTunnel(),
        getDeviceGroupList()
      ]);

      if (deviceGroupsRes.code === 0) {
        setDeviceGroups(deviceGroupsRes.data || []);
      } else {
        console.warn('获取设备组列表失败:', deviceGroupsRes.msg);
      }
      
      if (forwardsRes.code === 0) {
        const forwardsData = forwardsRes.data?.map((forward: any) => ({
          ...forward,
          serviceRunning: forward.status === 1
        })) || [];
        setForwards(forwardsData);
        setHasRuleList(true);
      } else {
        toast.error(tr(forwardsRes.msg || "获取转发列表失败"));
      }
      
      if (tunnelsRes.code === 0) {
        setTunnels(tunnelsRes.data || []);
      } else {
        console.warn('获取隧道列表失败:', tunnelsRes.msg);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  };

  const handleRefresh = async () => {
    setManualRefreshing(true);
    try {
      await loadData();
    } finally {
      setManualRefreshing(false);
    }
  };

  // 自动刷新：页面重新回到前台（切换标签页、从其他窗口切回）时立即刷新一次，停留在页面上时每 30 秒静默刷新一次，
  // 规则状态、入口/出口设备是否在线就不会停在旧数据上，不用再手动点刷新；刷新过程不切换到整页加载状态
  const loadDataRef = useRef(loadData);
  loadDataRef.current = loadData;
  useEffect(() => {
    const refreshIfVisible = () => {
      if (document.visibilityState === 'visible') loadDataRef.current(false);
    };
    const timer = window.setInterval(refreshIfVisible, 30000);
    document.addEventListener('visibilitychange', refreshIfVisible);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', refreshIfVisible);
    };
  }, []);

  // 表单验证
  const validateForm = (): boolean => {
    const newErrors: {[key: string]: string} = {};
    
    const nameError = ruleNameError(form.name.trim());
    if (nameError) newErrors.name = nameError;

    if (entryMode === 'tunnel') {
      if (!form.tunnelId) {
        newErrors.tunnelId = tr("关联隧道不能为空");
      }
    } else {
      if (!form.inDeviceGroupId) {
        newErrors.inDeviceGroupId = tr("入口设备组不能为空");
      } else if (entryDirectMode === 0 && !form.outDeviceGroupId) {
        newErrors.outDeviceGroupId = tr("该入口不允许直接转发，请选择出口");
      }
    }

    if (!form.remoteAddr.trim()) {
      newErrors.remoteAddr = tr("远程地址不能为空");
    } else {
      // 验证地址格式
      const addresses = form.remoteAddr.split('\n').map(addr => addr.trim()).filter(addr => addr);
      const ipv4Pattern = /^(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?):\d+$/;
      const domainPattern = /^[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?)*:\d+$/;
      
      for (let i = 0; i < addresses.length; i++) {
        const addr = addresses[i];
        if (!ipv4Pattern.test(addr) && !isBracketedIpv6Target(addr) && !domainPattern.test(addr)) {
          newErrors.remoteAddr = tr("第{0}行地址格式错误", i + 1);
          break;
        }
      }
    }
    
    if (form.inPort !== null && (form.inPort < 1 || form.inPort > 65535)) {
      newErrors.inPort = tr("端口号必须在1-65535之间");
    }
    
    if (selectedTunnel && selectedTunnel.inNodePortSta && selectedTunnel.inNodePortEnd && form.inPort) {
      if (form.inPort < selectedTunnel.inNodePortSta || form.inPort > selectedTunnel.inNodePortEnd) {
        newErrors.inPort = tr("端口号必须在{0}-{1}范围内", selectedTunnel.inNodePortSta, selectedTunnel.inNodePortEnd);
      }
    }

    if (form.speedLimit < 0) newErrors.speedLimit = tr("规则限速不能小于0");
    if (form.ipLimit < 0) newErrors.ipLimit = tr("IP 限制不能小于0");
    if (form.connLimit < 0) newErrors.connLimit = tr("连接数限制不能小于0");

    // 校验不通过时不再把输入框标红，而是弹出失败提示框（与服务端返回失败时的样式一致），
    // 标题带 400；一次只提示表单里排在最前面的那一项，改好再提交时依次提示下一项，不把所有问题堆在同一个框里
    const messages = Object.values(newErrors);
    if (messages.length > 0) {
      setErrors({});
      showApiFailure(isEdit ? tr("规则更新") : tr("规则创建"), { code: 400, msg: messages[0] });
      return false;
    }
    setErrors({});
    return true;
  };

  // 新增转发
  const handleAdd = () => {
    setCreateAccess(null);
    draftVersion.current++;
    setIsEdit(false);
    setAdvancedOpen(false);
    setForm({
      name: '',
      tunnelId: null,
      inPort: null,
      remoteAddr: '',
      interfaceName: '',
      strategy: 'fifo',
      weights: '',
      groupId: activeGroupFilter && activeGroupFilter > 0 ? activeGroupFilter : null,
      acceptProxyProtocol: 0,
      sendProxyProtocol: 0,
      ipLimit: 0,
      connLimit: 0,
      speedLimit: 0,
      inDeviceGroupId: null,
      outDeviceGroupId: null
    });
    setEntryMode('device');
    setErrors({});
    setModalOpen(true);
  };

  // 编辑转发
  const handleEdit = (forward: Forward) => {
    draftVersion.current++;
    setIsEdit(true);
    setAdvancedOpen(false);
    setForm({
      id: forward.id,
      userId: forward.userId,
      name: forward.name,
      tunnelId: forward.tunnelId,
      inPort: forward.inPort,
      remoteAddr: forward.remoteAddr.split(',').join('\n'),
      interfaceName: forward.interfaceName || '',
      strategy: forward.strategy || 'fifo',
      weights: forward.weights || '',
      groupId: forward.groupId ?? null,
      // 接受端只区分关闭与开启；兼容历史上保存的 v1/v2 值。
      acceptProxyProtocol: forward.acceptProxyProtocol ? 1 : 0,
      sendProxyProtocol: forward.sendProxyProtocol ?? 0,
      ipLimit: forward.ipLimit ?? 0,
      connLimit: forward.connLimit ?? 0,
      speedLimit: forward.speedLimit ?? 0,
      inDeviceGroupId: forward.inDeviceGroupId ?? null,
      outDeviceGroupId: forward.outDeviceGroupId ?? null
    });
    // 该规则最初通过设备组创建时沿用设备组模式，否则沿用旧版隧道模式
    setEntryMode(forward.inDeviceGroupId ? 'device' : 'tunnel');
    setErrors({});
    setModalOpen(true);
  };

  // 高级编辑：以 JSON 编辑单条规则。dest 总是显示，其它设置只显示与默认值不同的，所以保存时
  // 没写的设置按默认值（策略 fifo、不限速等）；name / listen_port 不显示，没写时沿用规则当前的值。
  // 键名与批量导出一致（dest / listen_port / name）
  const ADVANCED_KEYS = ['dest', 'listen_port', 'name', 'strategy', 'weights', 'interface', 'accept_proxy_protocol', 'send_proxy_protocol', 'ip_limit', 'conn_limit', 'speed_limit'];
  const ADVANCED_STRATEGIES = ['fifo', 'round', 'rand', 'hash', 'leastconn'];
  const [jsonTarget, setJsonTarget] = useState<Forward | null>(null);
  const [jsonText, setJsonText] = useState('');
  const [jsonLoading, setJsonLoading] = useState(false);
  const jsonDraftVersion = useRef(0);

  const forwardToAdvancedJson = (forward: Forward): Record<string, unknown> => {
    const json: Record<string, unknown> = {
      dest: (forward.remoteAddr || '').split(',').map(addr => addr.trim()).filter(Boolean),
    };
    if (forward.strategy && forward.strategy !== 'fifo') json.strategy = forward.strategy;
    if (forward.weights) json.weights = forward.weights.split(',').map(w => parseInt(w, 10) || 1);
    if (forward.interfaceName) json.interface = forward.interfaceName;
    if (forward.acceptProxyProtocol) json.accept_proxy_protocol = forward.acceptProxyProtocol;
    if (forward.sendProxyProtocol) json.send_proxy_protocol = forward.sendProxyProtocol;
    if (forward.ipLimit) json.ip_limit = forward.ipLimit;
    if (forward.connLimit) json.conn_limit = forward.connLimit;
    if (forward.speedLimit) json.speed_limit = forward.speedLimit;
    return json;
  };

  const handleOpenJsonEdit = (forward: Forward) => {
    jsonDraftVersion.current++;
    setJsonTarget(forward);
    setJsonText(JSON.stringify(forwardToAdvancedJson(forward)));
  };

  // 校验 JSON 并换成更新接口的参数；失败返回错误原因
  const parseAdvancedJson = (forward: Forward, text: string): { data?: Record<string, unknown>; error?: string } => {
    let json: any;
    try {
      json = JSON.parse(text);
    } catch {
      return { error: tr("JSON 格式错误") };
    }
    if (!json || typeof json !== 'object' || Array.isArray(json)) return { error: tr("应为 JSON 对象") };
    const name = json.name !== undefined ? String(json.name ?? '').trim() : forward.name.trim();
    const nameError = ruleNameError(name);
    if (nameError) return { error: nameError };
    const unknown = Object.keys(json).filter(key => !ADVANCED_KEYS.includes(key));
    if (unknown.length > 0) return { error: tr("不支持的字段：{0}，可用字段：{1}", unknown.join(tr("、")), ADVANCED_KEYS.join(tr("、"))) };

    const dest = Array.isArray(json.dest) ? json.dest : (json.dest != null ? [json.dest] : []);
    const addresses = dest.map((addr: unknown) => String(addr).trim()).filter(Boolean);
    if (addresses.length === 0) return { error: tr("dest 至少需要一个目标地址") };
    const nonNegativeInt = (key: string, value: unknown) => (Number.isInteger(value) && (value as number) >= 0) ? null : tr("{0} 应为非负整数", key);
    for (const key of ['listen_port', 'accept_proxy_protocol', 'send_proxy_protocol', 'ip_limit', 'conn_limit', 'speed_limit']) {
      if (json[key] !== undefined && json[key] !== null) {
        const err = nonNegativeInt(key, json[key]);
        if (err) return { error: err };
      }
    }
    if (json.listen_port != null && (json.listen_port < 1 || json.listen_port > 65535)) return { error: tr("listen_port 应在 1-65535 之间") };
    const strategy = json.strategy ?? 'fifo';
    if (!ADVANCED_STRATEGIES.includes(strategy)) return { error: tr("strategy 只能是 {0}", ADVANCED_STRATEGIES.join(' / ')) };
    let weights = '';
    if (json.weights != null) {
      if (!Array.isArray(json.weights) || json.weights.some((w: unknown) => !Number.isInteger(w) || (w as number) < 1)) {
        return { error: tr("weights 应为正整数数组") };
      }
      weights = json.weights.join(',');
    }
    // 只有多个目标、轮询 / 随机策略时权重才有意义
    if (addresses.length <= 1 || !strategySupportsWeights(strategy)) weights = '';

    const num = (key: string) => (json[key] != null ? json[key] : 0);
    return {
      data: {
        id: forward.id,
        userId: forward.userId,
        name,
        ...(forward.inDeviceGroupId
          ? { tunnelId: null, inDeviceGroupId: forward.inDeviceGroupId, outDeviceGroupId: forward.outDeviceGroupId ?? null }
          : { tunnelId: forward.tunnelId, inDeviceGroupId: null, outDeviceGroupId: null }),
        inPort: json.listen_port ?? forward.inPort,
        remoteAddr: addresses.join(','),
        interfaceName: json.interface != null ? String(json.interface) : '',
        strategy: addresses.length > 1 ? strategy : 'fifo',
        weights,
        groupId: forward.groupId ?? null,
        acceptProxyProtocol: num('accept_proxy_protocol'),
        sendProxyProtocol: num('send_proxy_protocol'),
        ipLimit: num('ip_limit'),
        connLimit: num('conn_limit'),
        speedLimit: num('speed_limit'),
      },
    };
  };

  const submitJsonEdit = async () => {
    if (!jsonTarget || jsonLoading) return;
    const submittedDraft = jsonDraftVersion.current;
    const { data, error } = parseAdvancedJson(jsonTarget, jsonText);
    if (error || !data) {
      showApiFailure(tr("规则更新"), { code: 400, msg: error });
      return;
    }
    setJsonLoading(true);
    try {
      const res = await updateForward(data);
      if (res.code === 0) {
        if (res.msg && res.msg.includes('离线')) {
          toast(tr(res.msg), { icon: <ToastWarningIcon />, duration: 6000 });
        } else {
          toast.success(tr("修改成功"));
        }
        if (submittedDraft === jsonDraftVersion.current) setJsonTarget(null);
        loadData(false);
      } else {
        showApiFailure(tr("规则更新"), res);
      }
    } catch {
      showApiFailure(tr("规则更新"), null);
    } finally {
      setJsonLoading(false);
    }
  };

  // 显示删除确认
  const handleDelete = (forward: Forward) => {
    setForwardToDelete(forward);
    setDeleteModalOpen(true);
  };

  // 确认删除转发
  const confirmDelete = async () => {
    if (!forwardToDelete) return;
    
    setDeleteLoading(true);
    try {
      const res = await deleteForward(forwardToDelete.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteModalOpen(false);
        loadData();
      } else {
        // 常规删除失败（如节点离线、节点端删除失败）：不再询问，直接强制删除（不验证节点端是否已删除对应的转发服务）
        const forceRes = await forceDeleteForward(forwardToDelete.id);
        if (forceRes.code === 0) {
          toast.success(tr("删除成功"));
          setDeleteModalOpen(false);
          loadData();
        } else {
          showApiFailure(tr("规则删除"), forceRes);
        }
      }
    } catch (error) {
      console.error('删除失败:', error);
      toast.error(tr("删除失败"));
    } finally {
      setDeleteLoading(false);
    }
  };

  // 处理隧道选择变化
  const handleTunnelChange = (tunnelId: string) => {
    setForm(prev => ({ ...prev, tunnelId: parseInt(tunnelId) }));
  };

  // 提交表单
  const handleSubmit = async () => {
    if (!showRuleRoute || submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;
    
    setSubmitLoading(true);
    try {
      const processedRemoteAddr = form.remoteAddr
        .split('\n')
        .map(addr => addr.trim())
        .filter(addr => addr)
        .join(',');

      const addressCount = processedRemoteAddr.split(',').length;
      
      // 根据入口模式，二选一填入 tunnelId 或 入口/出口设备组ID
      const entryFields = entryMode === 'tunnel'
        ? { tunnelId: form.tunnelId, inDeviceGroupId: null, outDeviceGroupId: null }
        : {
            tunnelId: null,
            inDeviceGroupId: form.inDeviceGroupId,
            outDeviceGroupId: entryDirectMode === 2 ? null : form.outDeviceGroupId,
          };

      let res;
      if (isEdit) {
        // 更新时确保包含必要字段
        const updateData = {
          id: form.id,
          userId: form.userId,
          name: form.name.trim(),
          ...entryFields,
          inPort: form.inPort,
          remoteAddr: processedRemoteAddr,
          interfaceName: form.interfaceName,
          strategy: addressCount > 1 ? form.strategy : 'fifo',
          weights: buildWeightsForSubmit(addressCount),
          groupId: form.groupId,
          acceptProxyProtocol: form.acceptProxyProtocol,
          sendProxyProtocol: form.sendProxyProtocol,
          ipLimit: form.ipLimit,
          connLimit: form.connLimit,
          speedLimit: form.speedLimit
        };
        res = await updateForward(updateData);
      } else {
        // 创建时不需要id和userId（后端会自动设置为当前登录用户）；
        // 管理员代用户创建时（isImpersonating）需显式带上目标用户ID
        const createData = {
          name: form.name.trim(),
          ...(isImpersonating ? { userId: impersonateUserId } : {}),
          ...entryFields,
          inPort: form.inPort,
          remoteAddr: processedRemoteAddr,
          interfaceName: form.interfaceName,
          strategy: addressCount > 1 ? form.strategy : 'fifo',
          weights: buildWeightsForSubmit(addressCount),
          groupId: form.groupId,
          acceptProxyProtocol: form.acceptProxyProtocol,
          sendProxyProtocol: form.sendProxyProtocol,
          ipLimit: form.ipLimit,
          connLimit: form.connLimit,
          speedLimit: form.speedLimit
        };
        res = await createForward(createData);
      }
      
      if (res.code === 0) {
        // 节点离线时后端仍会保存规则，但会带一句提醒（含"离线"字样）——这种情况用更醒目、停留更久的提示，
        // 让用户知道规则还没真的同步到节点，而不是被"创建成功"这种一闪而过的提示盖掉
        if (res.msg && res.msg.includes('离线')) {
          toast(tr(res.msg), { icon: <ToastWarningIcon />, duration: 6000 });
        } else {
          toast.success(isEdit ? tr("修改成功") : tr("创建成功"));
        }
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        showApiFailure(isEdit ? tr("规则更新") : tr("规则创建"), res);
      }
    } catch (error) {
      console.error('提交失败:', error);
      toast.error(tr("操作失败"));
    } finally {
      setSubmitLoading(false);
    }
  };

  // 处理服务开关
  const handleServiceToggle = async (forward: Forward) => {
    if (forward.status !== 1 && forward.status !== 0) {
      toast.error(tr("转发状态异常，无法操作"));
      return;
    }

    const targetState = !forward.serviceRunning;
    
    try {
      // 乐观更新UI
      setForwards(prev => prev.map(f => 
        f.id === forward.id 
          ? { ...f, serviceRunning: targetState }
          : f
      ));

      let res;
      if (targetState) {
        res = await resumeForwardService(forward.id);
      } else {
        res = await pauseForwardService(forward.id);
      }
      
      if (res.code === 0) {
        setForwards(prev => prev.map(f => 
          f.id === forward.id 
            ? { ...f, status: targetState ? 1 : 0, syncStage: null, syncPending: res.data?.syncPending === true }
            : f
        ));
      } else {
        // 操作失败，恢复UI状态
        setForwards(prev => prev.map(f => 
          f.id === forward.id 
            ? { ...f, serviceRunning: !targetState }
            : f
        ));
        showApiFailure(targetState ? tr("规则启动") : tr("规则暂停"), res);
      }
    } catch (error) {
      // 操作失败，恢复UI状态
      setForwards(prev => prev.map(f => 
        f.id === forward.id 
          ? { ...f, serviceRunning: !targetState }
          : f
      ));
      console.error('服务开关操作失败:', error);
      toast.error(tr("网络错误，操作失败"));
    }
  };

  // 诊断转发：规则被暂停/异常时，转发本身没在运行，诊断没有意义，不允许发起
  const handleDiagnose = async (forward: Forward) => {
    if (forward.status !== 1) {
      toast.error(tr("转发规则未处于正常状态，暂不能诊断"));
      return;
    }
    const requestId = ++diagnosisRequestId.current;
    setCurrentDiagnosisForward(forward);
    setDiagnosisModalOpen(true);
    setDiagnosisLoading(true);
    setDiagnosisResult(null);

    try {
      const response = await diagnoseForward(forward.id);
      if (requestId !== diagnosisRequestId.current) return;
      if (response.code === 0) {
        setDiagnosisResult(response.data);
      } else {
        // 诊断没发出去（没有设备、节点离线等）：提示原因，弹窗里按入口 / 出口设备组显示「无数据」
        toast.error(tr(response.msg || "诊断失败"));
        setDiagnosisResult({ forwardName: forward.name, timestamp: Date.now(), results: [] });
      }
    } catch (error) {
      if (requestId !== diagnosisRequestId.current) return;
      console.error('诊断失败:', error);
      toast.error(tr("网络错误，请重试"));
      setDiagnosisResult({ forwardName: forward.name, timestamp: Date.now(), results: [] });
    } finally {
      if (requestId === diagnosisRequestId.current) setDiagnosisLoading(false);
    }
  };

  // 格式化入口地址
  const formatInAddress = (ipString: string, port: number): string => {
    if (!ipString || !port) return '';
    
    const ips = ipString.split(',').map(ip => ip.trim()).filter(ip => ip);
    if (ips.length === 0) return '';
    
    if (ips.length === 1) {
      const ip = ips[0];
      if (ip.includes(':') && !ip.startsWith('[')) {
        return `[${ip}]:${port}`;
      } else {
        return `${ip}:${port}`;
      }
    }
    
    const firstIp = ips[0];
    let formattedFirstIp;
    if (firstIp.includes(':') && !firstIp.startsWith('[')) {
      formattedFirstIp = `[${firstIp}]`;
    } else {
      formattedFirstIp = firstIp;
    }
    
    return `${formattedFirstIp}:${port} (+${ips.length - 1})`;
  };

  // 格式化远程地址
  const formatRemoteAddress = (addressString: string): string => {
    if (!addressString) return '';
    
    const addresses = addressString.split(',').map(addr => addr.trim()).filter(addr => addr);
    if (addresses.length === 0) return '';
    if (addresses.length === 1) return addresses[0];
    
    return `${addresses[0]} (+${addresses.length - 1})`;
  };

  // 检查是否有多个地址
  const hasMultipleAddresses = (addressString: string): boolean => {
    if (!addressString) return false;
    const addresses = addressString.split(',').map(addr => addr.trim()).filter(addr => addr);
    return addresses.length > 1;
  };

  // 显示地址列表弹窗
  const showAddressModal = (addressString: string, port: number | null, title: string) => {
    if (!addressString) return;
    
    let addresses: string[];
    if (port !== null) {
      // 入口地址处理
      const ips = addressString.split(',').map(ip => ip.trim()).filter(ip => ip);
      if (ips.length <= 1) {
        copyToClipboard(formatInAddress(addressString, port), title);
        return;
      }
      addresses = ips.map(ip => {
        if (ip.includes(':') && !ip.startsWith('[')) {
          return `[${ip}]:${port}`;
        } else {
          return `${ip}:${port}`;
        }
      });
    } else {
      // 远程地址处理
      addresses = addressString.split(',').map(addr => addr.trim()).filter(addr => addr);
      if (addresses.length <= 1) {
        copyToClipboard(addressString, title);
        return;
      }
    }
    
    setAddressList(addresses.map((address, index) => ({
      id: index,
      address,
      copying: false
    })));
    setAddressModalTitle(tr("{0} ({1}个)", title, addresses.length));
    setAddressModalOpen(true);
  };

  // 复制到剪贴板
  const copyToClipboard = async (text: string, label: string = tr("内容")) => {
    try {
      const success = await copyText(text);
      if (success) {
        toast.success(tr("已复制{0}", label));
      } else {
        toast.error(tr("复制失败"));
      }
    } catch (error) {
      toast.error(tr("复制失败"));
    }
  };

  // 复制地址
  const copyAddress = async (addressItem: AddressItem) => {
    try {
      setAddressList(prev => prev.map(item => 
        item.id === addressItem.id ? { ...item, copying: true } : item
      ));
      await copyToClipboard(addressItem.address, tr("地址"));
    } catch (error) {
      toast.error(tr("复制失败"));
    } finally {
      setAddressList(prev => prev.map(item => 
        item.id === addressItem.id ? { ...item, copying: false } : item
      ));
    }
  };

  // 复制所有地址
  const copyAllAddresses = async () => {
    if (addressList.length === 0) return;
    const allAddresses = addressList.map(item => item.address).join('\n');
    await copyToClipboard(allAddresses, tr("所有地址"));
  };

  // 按列表顺序复制规则的可移植设置，每行一个 JSON 对象。
  const handleExport = async () => {
    const ids = new Set(getSelectedIds());
    const rules = getSortedForwards().filter(f => ids.has(f.id));
    if (rules.length === 0) {
      toast.error(tr("请先勾选要导出的规则"));
      return;
    }
    const groupNames = new Map(forwardGroups.map(group => [group.id, group.name]));
    if (rules.some(rule => rule.groupId != null && !groupNames.has(rule.groupId))) {
      toast.error(tr("部分规则的分组信息缺失，请刷新页面后重新导出"));
      return;
    }
    const text = rules
      .map(f => JSON.stringify({
        strategy: 'fifo',
        weights: [],
        interface: '',
        accept_proxy_protocol: 0,
        send_proxy_protocol: 0,
        ip_limit: 0,
        conn_limit: 0,
        speed_limit: 0,
        ...forwardToAdvancedJson(f),
        listen_port: f.inPort,
        name: f.name,
        paused: f.status !== 1,
        group: f.groupId == null ? null : groupNames.get(f.groupId),
      }))
      .join('\n');
    const success = await copyText(text).catch(() => false);
    if (success) {
      toast.success(tr("已复制 {0} 条规则", rules.length));
    } else {
      toast.error(tr("复制失败"));
    }
  };

  // 导入转发数据
  const handleImport = () => {
    setCreateAccess(null);
    importRequests.current.clear();
    completedImportRows.current.clear();
    setImportData('');
    setImportResults([]);
    setSelectedTunnelForImport(null);
    setImportInGroupId(null);
    setImportOutGroupId(null);
    setImportJson('');
    setImportJsonOpen(false);
    setImportModalOpen(true);
  };

  // 执行导入
  const normalizeImportOptions = (input: Record<string, unknown>) => {
    const options = { ...input };
    const aliases = {
      interface: 'interfaceName',
      accept_proxy_protocol: 'acceptProxyProtocol',
      send_proxy_protocol: 'sendProxyProtocol',
      ip_limit: 'ipLimit',
      conn_limit: 'connLimit',
      speed_limit: 'speedLimit',
    };
    for (const [alias, key] of Object.entries(aliases)) {
      if (options[alias] === undefined) continue;
      if (options[key] !== undefined && options[key] !== options[alias]) {
        throw new Error(tr("{0} 与 {1} 的值冲突", alias, key));
      }
      options[key] = options[alias];
      delete options[alias];
    }
    for (const key of ['ipLimit', 'connLimit', 'speedLimit']) {
      const value = options[key];
      if (value == null) continue;
      if ((typeof value !== 'number' && typeof value !== 'string') || !/^\d+$/.test(String(value))
        || Number(value) > 2147483647) throw new Error(tr("{0} 应为 0 至 2147483647 的整数", key));
      options[key] = Number(value);
    }
    return options;
  };

  const executeImport = async () => {
    if (accessReason !== null) return;
    if (!importData.trim()) {
      toast.error(tr("请输入要导入的数据"));
      return;
    }

    const importEntry = importDeviceGroups.find(g => g.id === importInGroupId);
    if (importMode === 'tunnel' && !selectedTunnelForImport) {
      toast.error(tr("请选择要导入的隧道"));
      return;
    }
    if (importMode === 'device') {
      if (!importInGroupId) {
        toast.error(tr("请选择入口"));
        return;
      }
      if (getDirectMode(importEntry) === 0 && !importOutGroupId) {
        toast.error(tr("该入口不允许直接转发，请选择出口"));
        return;
      }
    }

    // JSON 设置：必须是对象；目标地址（remoteAddr）以每行的为准，不允许覆盖
    let jsonOverrides: Record<string, unknown> = {};
    if (importJson.trim()) {
      try {
        const parsed = JSON.parse(importJson);
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error(tr("JSON 设置应为对象"));
        const { remoteAddr: _ignored, ...rest } = parsed as Record<string, unknown>;
        jsonOverrides = normalizeImportOptions(rest);
      } catch (error) {
        toast.error(error instanceof SyntaxError ? tr("JSON 设置格式错误，应为 JSON 对象") : String(error));
        return;
      }
    }
    const entryFields = importMode === 'tunnel'
      ? { tunnelId: selectedTunnelForImport, inDeviceGroupId: null, outDeviceGroupId: null }
      : { tunnelId: null, inDeviceGroupId: importInGroupId, outDeviceGroupId: getDirectMode(importEntry) === 2 ? null : importOutGroupId };

    setImportLoading(true);
    setImportResults([]); // 清空之前的结果

    try {
      const lines = importData.trim().split('\n').filter(line => line.trim());
      const occurrences = new Map<string, number>();
      
      for (let i = 0; i < lines.length; i++) {
        const line = lines[i].trim();
        const occurrence = (occurrences.get(line) ?? 0) + 1;
        occurrences.set(line, occurrence);
        const rowKey = JSON.stringify([scopeUserId, line, occurrence]);
        const previousMessage = completedImportRows.current.get(rowKey);
        if (previousMessage) {
          setImportResults(prev => [{ line, success: true, message: previousMessage }, ...prev]);
          continue;
        }

        // 两种格式：批量导出的 JSON（{"dest":["a.com:80"],"listen_port":1000,"name":"x"}，dest 也可以是字符串），
        // 或旧格式 目标地址|规则名|入口端口
        let remoteAddr: string;
        let name: string;
        let inPort: string | undefined;
        const rowOptions: Record<string, unknown> = {};
        if (line.startsWith('{')) {
          let parsed: any;
          try {
            parsed = JSON.parse(line);
          } catch {
            parsed = null;
          }
          if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
            setImportResults(prev => [{
              line,
              success: false,
              message: tr("JSON 格式错误")
            }, ...prev]);
            continue;
          }
          const dest = Array.isArray(parsed.dest) ? parsed.dest : (parsed.dest != null ? [parsed.dest] : []);
          remoteAddr = dest.map((addr: unknown) => String(addr).trim()).filter(Boolean).join(',');
          name = parsed.name != null ? String(parsed.name) : '';
          inPort = parsed.listen_port != null && parsed.listen_port !== '' ? String(parsed.listen_port) : undefined;
          if (parsed.paused !== undefined && typeof parsed.paused !== 'boolean') {
            setImportResults(prev => [{ line, success: false, message: tr("paused 应为布尔值") }, ...prev]);
            continue;
          }
          if (parsed.paused !== undefined) rowOptions.startPaused = parsed.paused;
          if (parsed.group !== undefined) {
            const group = forwardGroups.find(item => item.userId === scopeUserId && item.name === parsed.group);
            if (parsed.group !== null && !group && jsonOverrides.groupId === undefined) {
              setImportResults(prev => [{ line, success: false, message: tr("目标账户没有同名分组，请先创建分组或在 JSON 设置中指定 groupId") }, ...prev]);
              continue;
            }
            rowOptions.groupId = parsed.group === null ? null : (group?.id ?? jsonOverrides.groupId);
          }
          try {
            const options = normalizeImportOptions(parsed);
            for (const key of ['strategy', 'interfaceName', 'acceptProxyProtocol', 'sendProxyProtocol', 'ipLimit', 'connLimit', 'speedLimit']) {
              if (options[key] !== undefined) rowOptions[key] = options[key];
            }
          } catch (error) {
            setImportResults(prev => [{ line, success: false, message: String(error) }, ...prev]);
            continue;
          }
          if (parsed.weights !== undefined) {
            if (!Array.isArray(parsed.weights) || parsed.weights.some((weight: unknown) => !Number.isInteger(weight) || Number(weight) < 1)) {
              setImportResults(prev => [{ line, success: false, message: tr("weights 应为正整数数组") }, ...prev]);
              continue;
            }
            rowOptions.weights = parsed.weights.join(',');
          }
        } else {
          const parts = line.split('|');
          if (parts.length < 2) {
            setImportResults(prev => [{
              line,
              success: false,
              message: tr("格式错误：需要至少包含目标地址和转发名称")
            }, ...prev]);
            continue;
          }
          [remoteAddr, name, inPort] = parts;
        }
        
        name = name.trim();
        const nameError = ruleNameError(name);
        if (!remoteAddr.trim() || nameError) {
          setImportResults(prev => [{
            line,
            success: false,
            message: nameError || tr("目标地址不能为空")
          }, ...prev]);
          continue;
        }

        // 验证远程地址格式 - 支持单个地址或多个地址用逗号分隔
        const addresses = remoteAddr.trim().split(',');
        const addressPattern = /^[^:]+:\d+$/;
        const isValidFormat = addresses.every(addr => {
          const address = addr.trim();
          return addressPattern.test(address) || isBracketedIpv6Target(address);
        });
        
        if (!isValidFormat) {
          setImportResults(prev => [{
            line,
            success: false,
            message: tr("目标地址格式错误，应为 地址:端口 格式，IPv6 地址需加方括号，多个地址用逗号分隔")
          }, ...prev]);
          continue;
        }

        try {
          // 处理入口端口
          const portInput = inPort?.trim() || jsonOverrides.inPort;
          let portNumber: number | null = null;
          if (portInput != null && portInput !== '') {
            const portText = typeof portInput === 'string' || typeof portInput === 'number' ? String(portInput).trim() : '';
            const port = Number(portText);
            if (!/^\d+$/.test(portText) || port < 1 || port > 65535) {
              setImportResults(prev => [{
                line,
                success: false,
                message: tr("入口端口格式错误，应为1-65535之间的数字")
              }, ...prev]);
              continue;
            }
            portNumber = port;
          }

          // 调用创建转发接口
          // 优先级：默认值 < JSON 设置 < 每行配置；入口、出口以对话框里选的为准
          const startPaused = (rowOptions.startPaused ?? jsonOverrides.startPaused) === true;
          const payload = {
            strategy: 'fifo',
            ...jsonOverrides,
            ...rowOptions,
            ...(isImpersonating ? { userId: impersonateUserId } : {}),
            name,
            ...entryFields,
            inPort: portNumber,
            remoteAddr: remoteAddr.trim(),
          };
          if (payload.strategy != null && payload.strategy !== '' && ![...ADVANCED_STRATEGIES, 'rr', 'random', 'ha', 'lc'].includes(payload.strategy)) {
            setImportResults(prev => [{ line, success: false, message: tr("不支持的负载均衡策略") }, ...prev]);
            continue;
          }
          // 同一行的请求参数不变时复用 ID，包括已提交但响应丢失的情况。
          const fields = Object.entries(payload).sort(([a], [b]) => a.localeCompare(b));
          const requestKey = JSON.stringify([rowKey, fields]);
          const requestId = importRequests.current.get(requestKey) ??
            Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('');
          importRequests.current.set(requestKey, requestId);
          const response = await createForward({ ...payload, importRequestId: requestId });

          if (response.code === 0) {
            const message = response.data?.syncPending === true ? tr("已创建，等待节点同步")
              : startPaused ? tr("已创建，保持暂停") : tr("创建成功");
            completedImportRows.current.set(rowKey, message);
            setImportResults(prev => [{
              line,
              success: true,
              message,
              forwardName: name
            }, ...prev]);
          } else {
            setImportResults(prev => [{
              line,
              success: false,
              message: tr(response.msg || "创建失败")
            }, ...prev]);
          }
        } catch (error) {
          setImportResults(prev => [{
            line,
            success: false,
            message: tr("网络错误，创建失败")
          }, ...prev]);
        }
      }
      
      
      toast(tr("导入结束，请查看逐条结果"));
      
      // 导入完成后刷新转发列表
      await loadData(false);
    } catch (error) {
      console.error('导入失败:', error);
      toast.error(tr("导入过程中发生错误"));
    } finally {
      setImportLoading(false);
    }
  };

  // 获取状态显示
  const getStatusDisplay = (key: string) => {
    switch (key) {
      case '1':
        return { color: 'success', text: tr("正常") };
      case '0':
        return { color: 'warning', text: tr("已暂停") };
      case '-1':
        return { color: 'danger', text: tr("异常") };
      case 'queued':
        return { color: 'default', text: tr("待同步") };
      case 'syncing':
        return { color: 'primary', text: tr("同步中") };
      case 'retry':
        return { color: 'warning', text: tr("等待重试") };
      case 'exhausted':
        return { color: 'danger', text: tr("重试已达上限") };
      case 'unbound':
        return { color: 'warning', text: tr("等待绑定设备") };
      case 'offline':
        return { color: 'warning', text: tr("等待设备上线") };
      default:
        return { color: 'default', text: tr("未知") };
    }
  };

  // 只有轮询、随机策略按权重分配流量；主备、IP 哈希不使用权重
  const strategySupportsWeights = (strategy: string) => strategy === 'round' || strategy === 'rand';

  // 第 index 个目标地址当前的权重（没填或不是正整数按 1）
  const weightAt = (weights: string, index: number): number => {
    const value = parseInt((weights || '').split(',')[index] ?? '', 10);
    return value > 0 ? value : 1;
  };

  const updateRemoteAddresses = (remoteAddr: string) => {
    setForm(prev => {
      if (!prev.weights) return { ...prev, remoteAddr };

      const targets = (text: string) => text.split('\n').map(line => line.trim()).filter(Boolean);
      const previous = targets(prev.remoteAddr);
      const weights = prev.weights.split(',');
      const byAddress = new Map<string, string[]>();
      // 同一地址可重复出现，按原来的出现次序取回各自的权重。
      for (let i = previous.length - 1; i >= 0; i--) {
        const address = previous[i];
        if (!byAddress.has(address)) byAddress.set(address, []);
        byAddress.get(address)!.push(weights[i] || '1');
      }
      const nextWeights = targets(remoteAddr).map(address => byAddress.get(address)?.pop() || '1');
      return { ...prev, remoteAddr, weights: nextWeights.join(',') };
    });
  };

  const updateWeight = (index: number, count: number, value: number) => {
    setForm(prev => {
      const next = Array.from({ length: count }, (_, i) => weightAt(prev.weights, i));
      next[index] = value > 0 ? value : 1;
      return { ...prev, weights: next.join(',') };
    });
  };

  // 提交时的权重字符串：只有多个目标地址且策略支持权重、并且确实有大于 1 的权重时才保存，否则存空（不加权）
  const buildWeightsForSubmit = (addressCount: number): string => {
    if (addressCount <= 1 || !strategySupportsWeights(form.strategy)) return '';
    const list = Array.from({ length: addressCount }, (_, i) => weightAt(form.weights, i));
    return list.some(w => w > 1) ? list.join(',') : '';
  };

  // 获取策略显示：设置了权重的轮询、随机显示为「加权轮询」「加权随机」
  const getStrategyDisplay = (strategy: string, weights?: string) => {
    const weighted = strategySupportsWeights(strategy) && (weights || '').split(',').some(w => parseInt(w, 10) > 1);
    switch (strategy) {
      case 'fifo':
        return { color: 'primary', text: tr("故障转移") };
      case 'round':
        return { color: 'success', text: weighted ? tr("加权轮询") : tr("轮询") };
      case 'rand':
        return { color: 'warning', text: weighted ? tr("加权随机") : tr("随机") };
      case 'hash':
        return { color: 'secondary', text: 'ip_hash' };
      case 'leastconn':
        return { color: 'secondary', text: tr("最小连接数") };
      default:
        return { color: 'default', text: tr("未知") };
    }
  };

  // 获取地址数量
  const getAddressCount = (addressString: string): number => {
    if (!addressString) return 0;
    const addresses = addressString.split('\n').map(addr => addr.trim()).filter(addr => addr);
    return addresses.length;
  };

  // 获取当前用户名下、经分组筛选与搜索关键字过滤后的转发列表
  const getSortedForwards = (): Forward[] => {
    if (!forwards || forwards.length === 0) return [];

    // 默认只显示当前登录用户自己的转发；管理员带 ?userId= 进入时（用户管理页"管理转发规则"），
    // 改为只显示该目标用户的转发
    let filteredForwards = forwards;
    if (scopeUserId !== null) {
      filteredForwards = forwards.filter(forward => forward.userId === scopeUserId);
    }

    // 按分组过滤：null=全部，-1=未分组，否则按分组ID过滤
    if (activeGroupFilter === -1) {
      filteredForwards = filteredForwards.filter(forward => !forward.groupId);
    } else if (activeGroupFilter !== null) {
      filteredForwards = filteredForwards.filter(forward => forward.groupId === activeGroupFilter);
    }

    filteredForwards = filteredForwards.filter(forward => matchRuleSearch(forward, searchFilters));

    // 状态筛选：表头「状态」列的漏斗图标，可多选
    if (statusFilter.length > 0) {
      filteredForwards = filteredForwards.filter(forward => statusFilter.includes(getRuleStatusKey(forward)));
    }

    return [...filteredForwards].sort((a, b) => (a.inx ?? 0) - (b.inx ?? 0) || a.id - b.id);
  };

  // 根据设备组 ID 查找设备组（用于表格里入口/出口的名称、是否已配置设备、流量倍率标签）
  const findDeviceGroup = (id?: number | null) => (id ? deviceGroups.find(g => g.id === id) : undefined);

  // 已暂停的规则优先显示暂停状态。
  const getRuleStatusKey = (forward: Forward): string => {
    if (forward.status === 0) return '0';
    if (forward.syncStage && forward.syncStage !== 'queued') return forward.syncStage;
    if (forward.status === 1) {
      const groups = [findDeviceGroup(forward.inDeviceGroupId), findDeviceGroup(forward.outDeviceGroupId)].filter(Boolean) as DeviceGroupOption[];
      if (groups.some(group => deviceStatusTag(group).text === tr("无设备"))) return 'unbound';
      if (groups.some(group => !isDeviceGroupOnline(group))) return 'offline';
    }
    return forward.syncStage === 'queued' || forward.syncPending ? 'queued' : String(forward.status);
  };

  // 当前页要显示的规则：先按表头排序（若点击过），再按分页截取
  const getDisplayForwards = (): Forward[] => {
    const list = getSortedForwards();
    let sorted = list;
    if (sortDescriptor?.column) {
      const dir = sortDescriptor.direction === 'descending' ? -1 : 1;
      const valueOf = (f: Forward): string | number => {
        switch (sortDescriptor.column) {
          case 'id': return f.id;
          case 'name': return f.name.toLowerCase();
          case 'in': return (findDeviceGroup(f.inDeviceGroupId)?.name || f.tunnelName || '').toLowerCase();
          case 'out': return (findDeviceGroup(f.outDeviceGroupId)?.name || f.remoteAddr || '').toLowerCase();
          case 'flow': return (f.inFlow || 0) + (f.outFlow || 0);
          case 'status': return f.status;
          default: return 0;
        }
      };
      sorted = [...list].sort((a, b) => {
        const va = valueOf(a), vb = valueOf(b);
        if (typeof va === 'string' && typeof vb === 'string') return va.localeCompare(vb, locale) * dir;
        return ((va as number) - (vb as number)) * dir;
      });
    }
    const totalPages = Math.max(1, Math.ceil(sorted.length / pageSize));
    const safePage = Math.min(page, totalPages);
    return sorted.slice((safePage - 1) * pageSize, safePage * pageSize);
  };

  // 手动排序：拖动排序列的把手调整顺序，按排序值（inx）保存。点了表头排序时按表头排，不能拖动
  const canDragSort = !sortDescriptor?.column;
  const handleForwardRowDrop = async (draggedId: number, targetId: number) => {
    if (!canDragSort || draggedId === targetId) return;
    const ordered = [...forwards].sort((a, b) => (a.inx ?? 0) - (b.inx ?? 0) || a.id - b.id);
    const from = ordered.findIndex(f => f.id === draggedId);
    const to = ordered.findIndex(f => f.id === targetId);
    if (from === -1 || to === -1) return;
    const [moved] = ordered.splice(from, 1);
    ordered.splice(to, 0, moved);
    const previous = forwards;
    const orderById = new Map(ordered.map((f, index) => [f.id, index]));
    setForwards(prev => prev.map(f => ({ ...f, inx: orderById.get(f.id) ?? f.inx })));
    try {
      const res = await updateForwardOrder({ forwards: ordered.map((f, index) => ({ id: f.id, inx: index })) });
      if (res.code !== 0) {
        setForwards(previous);
        toast.error(tr(res.msg || "排序保存失败"));
      }
    } catch (error) {
      setForwards(previous);
      toast.error(tr("排序保存失败"));
    }
  };

  // 已选中的规则 ID（供右侧工具列的批量操作使用）
  const getSelectedIds = (): number[] => {
    // 只对当前页可见的规则生效，避免「全选」误操作到翻页后看不到的规则
    const list = getDisplayForwards();
    if (selectedKeys === 'all') return list.map(f => f.id);
    return Array.from(selectedKeys as Set<any>).map(k => Number(k)).filter(id => list.some(f => f.id === id));
  };

  // 复制规则：以现有规则为模板打开"新增"弹窗，端口留空以便重新分配
  const handleCopyRule = (forward: Forward) => {
    setCreateAccess(null);
    draftVersion.current++;
    setIsEdit(false);
    setAdvancedOpen(false);
    setForm({
      name: copyRuleName(forward.name),
      tunnelId: forward.tunnelId,
      inPort: null,
      remoteAddr: forward.remoteAddr.split(',').join('\n'),
      interfaceName: forward.interfaceName || '',
      strategy: forward.strategy || 'fifo',
      weights: forward.weights || '',
      groupId: forward.groupId ?? null,
      acceptProxyProtocol: forward.acceptProxyProtocol ? 1 : 0,
      sendProxyProtocol: forward.sendProxyProtocol ?? 0,
      ipLimit: forward.ipLimit ?? 0,
      connLimit: forward.connLimit ?? 0,
      speedLimit: forward.speedLimit ?? 0,
      inDeviceGroupId: forward.inDeviceGroupId ?? null,
      outDeviceGroupId: forward.outDeviceGroupId ?? null
    });
    setEntryMode(forward.inDeviceGroupId ? 'device' : 'tunnel');
    setErrors({});
    setModalOpen(true);
  };

  // 未指定目标状态时逐条切换，显式启动或暂停时跳过已是目标状态的规则。
  const handleBatchServiceChange = async (running?: boolean) => {
    const selected = new Set(getSelectedIds());
    if (selected.size === 0 || batchBusy) return;
    const rules = forwards.filter(rule => selected.has(rule.id));
    const targets = running === undefined ? rules : rules.filter(rule => rule.status !== Number(running));
    const skipped = rules.length - targets.length;
    if (targets.length === 0) {
      toast(tr("已跳过 {0} 条目标状态相同的规则", skipped));
      return;
    }

    setBatchBusy(true);
    try {
      const results = await Promise.allSettled(targets.map(rule => {
        const start = running ?? !rule.serviceRunning;
        return start ? resumeForwardService(rule.id) : pauseForwardService(rule.id);
      }));
      let failed = 0;
      let pending = 0;
      for (const result of results) {
        if (result.status === 'rejected' || result.value.code !== 0) failed++;
        else if (result.value.data?.syncPending === true) pending++;
      }
      const completed = targets.length - failed - pending;
      const summary = [
        completed && tr("{0} 条已完成", completed),
        pending && tr("{0} 条等待节点同步", pending),
        failed && tr("{0} 条操作失败", failed),
        skipped && tr("{0} 条已跳过", skipped),
      ].filter(Boolean).join(tr("，"));
      toast[failed ? 'error' : 'success'](summary);
      await loadData(false);
    } finally {
      setBatchBusy(false);
    }
  };

  // 批量删除：先弹出确认框（与其它删除确认同样的样式），确定后再删除
  const [batchDeleteOpen, setBatchDeleteOpen] = useState(false);
  const handleBatchDelete = () => {
    if (getSelectedIds().length === 0) return;
    setBatchDeleteOpen(true);
  };
  const confirmBatchDelete = async () => {
    const ids = getSelectedIds();
    if (ids.length === 0 || batchBusy) return;
    setBatchBusy(true);
    try {
      // 与单条删除一致：常规删除失败的直接强制删除（不验证节点端是否已删除对应的转发服务）
      const results = await Promise.all(ids.map(async id => {
        const res = await deleteForward(id);
        return res.code === 0 ? res : forceDeleteForward(id);
      }));
      const failed = results.filter(r => r.code !== 0).length;
      toast[failed > 0 ? 'error' : 'success'](failed > 0 ? tr("{0} 条删除失败", failed) : tr("删除成功"));
      setBatchDeleteOpen(false);
      setSelectedKeys(new Set([]));
      await loadData(false);
    } finally {
      setBatchBusy(false);
    }
  };

  // 清空流量：只把选中规则自己的已用流量统计归零，不影响账号的流量额度
  const [clearFlowOpen, setClearFlowOpen] = useState(false);
  const [clearFlowLoading, setClearFlowLoading] = useState(false);
  const handleBatchClearFlow = () => {
    if (getSelectedIds().length === 0) return;
    setClearFlowOpen(true);
  };
  const confirmClearFlow = async () => {
    const ids = getSelectedIds();
    if (ids.length === 0) return;
    setClearFlowLoading(true);
    try {
      const res = await clearForwardFlow(ids);
      if (res.code === 0) {
        toast.success(tr("规则流量已重置"));
        setClearFlowOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        showApiFailure(tr("重置规则流量"), res);
      }
    } catch {
      showApiFailure(tr("重置规则流量"), null);
    } finally {
      setClearFlowLoading(false);
    }
  };

  const myForwards = getSortedForwards();
  const displayForwards = getDisplayForwards();
  const myForwardsAll = forwards.filter(f => f.userId === scopeUserId);
  const scopedForwardGroups = forwardGroups.filter(g => g.userId === scopeUserId);
  const selectedIds = getSelectedIds();
  const batchActionsDisabled = selectedIds.length === 0 || batchBusy;
  const GB = 1024 * 1024 * 1024;
  const usedGiB = ((packageInfo?.inFlow || 0) + (packageInfo?.outFlow || 0)) / GB;

  const flowExhausted = packageInfo && (packageInfo.flow <= 0 || usedGiB >= packageInfo.flow);
  const expired = packageInfo && (!isTimeConfigured(packageInfo.expTime) || packageInfo.expTime < Date.now());

  return (

      <div className={`management-page pl-4 lg:pl-6 py-5 lg:py-6 forward-page ${isMobile ? "pr-4" : "pr-16"}`}>
        <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <div className="flex items-center gap-4 flex-wrap">
            <h1 className="text-base font-semibold text-foreground">
              {isImpersonating ? tr("用户转发规则{0} (UID={1})", impersonateUserName ? ` ${impersonateUserName}` : '', impersonateUserId) : tr("我的转发规则")}
            </h1>
            <Button size="sm" variant="bordered" startContent={<IconSearch />} onPress={() => setSearchModalOpen(true)}>{activeSearchCount > 0 ? tr("搜索规则（{0}）", activeSearchCount) : tr("搜索规则")}</Button>
            <Button size="sm" variant="bordered" startContent={<SyncOutlined />} isDisabled={manualRefreshing} onPress={handleRefresh}>{tr("刷新")}</Button>
            <Button size="sm" variant="bordered" startContent={<IconStats />} onPress={openStats}>{tr("统计数据")}</Button>
          </div>
          <div className="flex items-center gap-2">
            {isImpersonating && window.opener && (
              <Button size="sm" variant="bordered" onPress={() => window.close()}>{tr("关闭窗口")}</Button>
            )}
            {isImpersonating && !window.opener && (
              <Button size="sm" variant="bordered" onPress={() => navigate('/user')}>{tr("← 返回用户管理")}</Button>
            )}
          </div>
        </CardHeader>
        <CardBody className="p-6 gap-3.5">

        {/* 信息 / 分组筛选条：流量、到期时间、规则数都是当前页面所属用户（scopeUserId）的数据，
            管理员代管其他用户时显示的是目标用户本人的套餐信息，不是管理员自己的；
            管理分组、按分组筛选、未分组数量在代管模式下同样可用 */}
        <div className={`flex flex-wrap items-center gap-3.5 -mt-px ${summaryReady ? '' : 'invisible'}`}>
          <span className="rounded border border-default-200 dark:border-[#424242] dark:bg-[#1d1d1d] px-[7px] py-0.5 text-xs text-foreground">
            {tr("流量:")} <span className={flowExhausted ? 'text-orange-500' : ''}>{packageInfo ? `${usedGiB.toFixed(2)} GiB / ${packageInfo.flow.toFixed(2)} GiB` : '—'}</span>
          </span>
          <span className="rounded border border-default-200 dark:border-[#424242] dark:bg-[#1d1d1d] px-[7px] py-0.5 text-xs text-foreground">
            {tr("到期:")} <span className={expired || flowExhausted ? 'text-orange-500' : ''}>{packageInfo ? formatExpiryTime(packageInfo.expTime) : '—'}</span>
          </span>
          <span className="rounded border border-default-200 dark:border-[#424242] dark:bg-[#1d1d1d] px-[7px] py-0.5 text-xs text-foreground">{tr("规则数:")} {hasRuleList ? myForwardsAll.length : '—'} / {packageInfo?.num ?? '—'}</span>
          <Button size="sm" variant="bordered" className="border-dashed" startContent={<SettingOutlined />} onPress={() => setGroupManageModalOpen(true)}>{tr("管理分组")}</Button>
          <Chip
            size="sm"
            variant={activeGroupFilter === null ? 'solid' : 'light'}
            color={activeGroupFilter === null ? 'primary' : 'default'}
            className="-ml-0.5 cursor-pointer rounded h-[22px]"
            onClick={() => setActiveGroupFilter(null)}
          >
            {tr("全部")}
          </Chip>
          <Chip
            size="sm"
            variant={activeGroupFilter === -1 ? 'solid' : 'light'}
            color={activeGroupFilter === -1 ? 'primary' : 'default'}
            className="-ml-2.5 cursor-pointer rounded h-[22px]"
            onClick={() => setActiveGroupFilter(-1)}
          >
            {tr("未分组 (")}{hasRuleList ? myForwardsAll.filter(f => !f.groupId).length : '—'})
          </Chip>
          {scopedForwardGroups.map(group => (
            <Chip
              key={group.id}
              size="sm"
              variant={activeGroupFilter === group.id ? 'solid' : 'light'}
              color={activeGroupFilter === group.id ? 'primary' : 'default'}
              className="-ml-2.5 cursor-pointer rounded h-[22px]"
              onClick={() => setActiveGroupFilter(group.id)}
            >
              {group.name} ({group.ruleCount})
            </Chip>
          ))}
        </div>

        {/* 工具列 */}
        <div className="forward-toolbar flex flex-wrap items-center gap-3.5">
          <Button size="sm" variant="bordered" startContent={<IconAddSingle />} onPress={handleAdd}>{tr("添加规则")}</Button>
          <Button size="sm" variant="bordered" startContent={<IconImport />} onPress={handleImport}>{tr("批量导入")}</Button>
          <Button size="sm" variant="bordered" startContent={<IconExport />} isDisabled={selectedIds.length === 0} onPress={handleExport}>{tr("批量导出")}</Button>
          <Button size="sm" variant="bordered" startContent={<IconToggle />} isDisabled={batchActionsDisabled} onPress={() => handleBatchServiceChange()}>{tr("批量切换")}</Button>
          {selectedIds.length > 0 && <Button size="sm" variant="bordered" startContent={<IconPause />} isDisabled={batchActionsDisabled} onPress={() => handleBatchServiceChange(false)}>{tr("批量暂停")}</Button>}
          {selectedIds.length > 0 && <Button size="sm" variant="bordered" startContent={<IconPlay />} isDisabled={batchActionsDisabled} onPress={() => handleBatchServiceChange(true)}>{tr("批量启动")}</Button>}
          <Button size="sm" variant="bordered" startContent={<IconFlow />} isDisabled={selectedIds.length === 0} onPress={handleBatchClearFlow}>{tr("清空流量")}</Button>
          <Button size="sm" variant="bordered" startContent={<IconDelete />} isDisabled={batchActionsDisabled} onPress={handleBatchDelete}>{tr("删除选中")}</Button>
        </div>

        {/* 规则列表 */}
        {/* 没有规则或筛选后没有匹配时也保留表格：表头（含状态筛选图标）始终可见，表体显示「暂无数据」 */}
        <div>
              <RowReorder items={displayForwards} disabled={!canDragSort} onMove={handleForwardRowDrop}>
                <CheckboxTable
                  removeWrapper
                  aria-label={tr("我的转发规则列表")}
                  selectionMode="multiple"
                  selectedKeys={selectedKeys}
                  onSelectionChange={setSelectedKeys}
                  sortDescriptor={sortDescriptor}
                  onSortChange={(d) => { setSortDescriptor(nextSort(sortDescriptor, d)); setPage(1); }}
                  classNames={{ base: "w-full", table: "w-full management-table-selectable forward-table", th: "management-table-heading", td: "management-table-cell", sortIcon: "hidden" }}
                >
                  <TableHeader>
                    {[
                      ...(displayForwards.length ? [
                        <TableColumn key="reorder" className="w-16">{tr("排序")}</TableColumn>,
                        <TableColumn key="id" allowsSorting><SortableHeader label="ID" columnKey="id" sort={sortDescriptor} /></TableColumn>,
                      ] : []),
                      <TableColumn key="name" allowsSorting><SortableHeader label={tr("规则名")} columnKey="name" sort={sortDescriptor} /></TableColumn>,
                      <TableColumn key="in" allowsSorting><SortableHeader label={tr("入口")} columnKey="in" sort={sortDescriptor} /></TableColumn>,
                      <TableColumn key="out" allowsSorting><SortableHeader label={tr("出口")} columnKey="out" sort={sortDescriptor} /></TableColumn>,
                      <TableColumn key="flow" allowsSorting><SortableHeader label={tr("已用流量")} columnKey="flow" sort={sortDescriptor} /></TableColumn>,
                      <TableColumn key="status">
                        <div className="flex items-center justify-between gap-1.5">
                          {tr("状态")}
                          <Popover placement="bottom-start">
                            <PopoverTrigger>
                              <button
                                type="button"
                                aria-label={tr("筛选状态")}
                                title={tr("筛选状态")}
                                className={`table-filter-button inline-flex items-center justify-center rounded p-0.5 transition-colors ${statusFilter.length > 0 ? 'text-primary' : 'text-default-400 hover:text-default-600'}`}
                              >
                                <IconFilter />
                              </button>
                            </PopoverTrigger>
                            <PopoverContent>
                              <div className="p-2 min-w-[120px]">
                                <CheckboxGroup
                                  aria-label={tr("状态筛选")}
                                  size="sm"
                                  value={statusFilter}
                                  onValueChange={(values) => { setStatusFilter(values); setPage(1); }}
                                >
                                  <Checkbox value="1">{tr("正常")}</Checkbox>
                                  <Checkbox value="0">{tr("已暂停")}</Checkbox>
                                  <Checkbox value="-1">{tr("异常")}</Checkbox>
                                  {['queued', 'syncing', 'unbound', 'offline', 'retry', 'exhausted'].map(key => (
                                    <Checkbox key={key} value={key}>{getStatusDisplay(key).text}</Checkbox>
                                  ))}
                                </CheckboxGroup>
                                <Button size="sm" variant="light" className="table-filter-button mt-2 w-full" isDisabled={statusFilter.length === 0} onPress={() => { setStatusFilter([]); setPage(1); }}>{tr("清除筛选")}</Button>
                              </div>
                            </PopoverContent>
                          </Popover>
                        </div>
                      </TableColumn>,
                      <TableColumn key="actions">{tr("操作")}</TableColumn>,
                    ]}
                  </TableHeader>
                  <TableBody items={loading ? [] : displayForwards} emptyContent={<EmptyState loading={loading} />}>
                    {(forward) => {
                      const statusDisplay = getStatusDisplay(getRuleStatusKey(forward));
                      const strategyDisplay = getStrategyDisplay(forward.strategy, forward.weights);
                      const inGroup = findDeviceGroup(forward.inDeviceGroupId);
                      const outGroup = findDeviceGroup(forward.outDeviceGroupId);
                      return (
                        <TableRow key={forward.id}>
                          <TableCell>
                            {canDragSort && <RowReorderHandle id={forward.id} name={forward.name} />}
                          </TableCell>
                          <TableCell className="whitespace-nowrap tabular-nums">#{forward.id}</TableCell>
                          <TableCell className="whitespace-nowrap text-sm text-foreground">{forward.name}</TableCell>
                          <TableCell>
                            {/* 第一行：入口名称 + 设备状态、倍率标签；第二行：完整入口地址（地址:端口），多个地址时可点开列表 */}
                            <div className="space-y-1.5">
                              <div className="flex items-center gap-1.5 whitespace-nowrap text-sm text-foreground">
                                <span>{inGroup ? tr("入口: {0}", inGroup.name) : tr("隧道: {0}", forward.tunnelName || '—')}</span>
                                {inGroup && (
                                  <>
                                    <RuleTag color={deviceStatusTag(inGroup).color}>{deviceStatusTag(inGroup).text}</RuleTag>
                                    <RuleTag color="success">{tr("倍率")} {inGroup.ratio ?? 0}</RuleTag>
                                  </>
                                )}
                              </div>
                              <button type="button"
                                className={`w-full text-left disabled:cursor-text text-sm text-foreground break-all outline-none! focus-visible:underline ${hasMultipleAddresses(forward.inIp) ? 'cursor-pointer hover:text-primary' : ''}`}
                                disabled={!hasMultipleAddresses(forward.inIp)}
                                onClick={() => showAddressModal(forward.inIp, forward.inPort, tr("入口地址"))}
                              >
                                {formatInAddress(forward.inIp, forward.inPort) || (forward.inPort ? tr("端口: {0}", forward.inPort) : '—')}
                              </button>
                            </div>
                          </TableCell>
                          <TableCell>
                            {/* 第一行：出口名称（没有出口为直连）+ 设备状态、倍率、负载策略标签；第二行：目标地址 */}
                            <div className="space-y-1.5">
                              <div className="flex items-center gap-1.5 whitespace-nowrap text-sm text-foreground">
                                <span>{outGroup ? tr("出口: {0}", outGroup.name) : (forward.remoteAddr ? tr("出口: 直连") : '—')}</span>
                                {outGroup && (
                                  <>
                                    <RuleTag color={deviceStatusTag(outGroup).color}>{deviceStatusTag(outGroup).text}</RuleTag>
                                    <RuleTag color="success">{tr("倍率")} {outGroup.ratio ?? 0}</RuleTag>
                                  </>
                                )}
                                {getAddressCount(forward.remoteAddr.split(',').join('\n')) > 1 && (
                                  <RuleTag color={strategyDisplay.color}>{strategyDisplay.text}</RuleTag>
                                )}
                              </div>
                              <button type="button"
                                className={`w-full text-left disabled:cursor-text text-sm text-foreground break-all outline-none! focus-visible:underline ${hasMultipleAddresses(forward.remoteAddr) ? 'cursor-pointer hover:text-primary' : ''}`}
                                disabled={!hasMultipleAddresses(forward.remoteAddr)}
                                onClick={() => showAddressModal(forward.remoteAddr, null, tr("目标地址"))}
                              >
                                {formatRemoteAddress(forward.remoteAddr)}
                              </button>
                            </div>
                          </TableCell>
                          {/* 已用流量统一按 GiB 显示两位小数，与顶部流量信息一致 */}
                          <TableCell className="whitespace-nowrap">{(((forward.inFlow || 0) + (forward.outFlow || 0)) / (1024 * 1024 * 1024)).toFixed(2)} GiB</TableCell>
                          <TableCell>
                            {/* 悬停显示规则最近更新时间（没更新过的按创建时间），提示框与操作按钮同一深色样式 */}
                            <Tooltip
                              content={tr("最近更新: {0}", formatUpdateTime(forward.updatedTime ?? forward.createdTime))}
                              placement="top"
                              showArrow
                              delay={100}
                              closeDelay={0}
                              offset={8}
                              classNames={{
                                base: "before:bg-[#424242]",
                                content: "min-h-[34px] rounded-md bg-[#424242] px-2 py-1.5 text-sm text-white shadow-medium whitespace-nowrap",
                              }}
                            >
                              <span className={`text-sm whitespace-nowrap cursor-default ${STATUS_TEXT_STYLES[statusDisplay.color] || STATUS_TEXT_STYLES.default}`}>{statusDisplay.text}</span>
                            </Tooltip>
                          </TableCell>
                          <TableCell>
                            <div className="flex items-center gap-1">
                              <TipButton isIconOnly size="sm" variant="flat" title={forward.serviceRunning ? tr("暂停") : tr("启动")} isDisabled={forward.status !== 1 && forward.status !== 0} onPress={() => handleServiceToggle(forward)}>
                                {forward.serviceRunning ? <IconPause /> : <IconPlay />}
                              </TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" title={forward.status === 1 ? tr("诊断") : tr("仅正常状态下可诊断")} isDisabled={forward.status !== 1} onPress={() => handleDiagnose(forward)}><IconHelp /></TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" title={tr("复制")} onPress={() => handleCopyRule(forward)}><IconCopy /></TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" title={tr("编辑")} onPress={() => handleEdit(forward)}><IconEdit /></TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" title={tr("高级编辑")} aria-label={tr("高级编辑")} onPress={() => handleOpenJsonEdit(forward)}><EditFilled /></TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" color="danger" title={tr("删除")} onPress={() => handleDelete(forward)}><IconDelete /></TipButton>
                            </div>
                          </TableCell>
                        </TableRow>
                      );
                    }}
                  </TableBody>
                </CheckboxTable>
              </RowReorder>
              <div className="border-t border-default-100">
                {myForwards.length > 0 && (
                  <TablePagination
                    total={myForwards.length}
                    page={Math.min(page, Math.max(1, Math.ceil(myForwards.length / pageSize)))}
                    pageSize={pageSize}
                    onPageChange={setPage}
                    onPageSizeChange={(size) => { setPageSize(size); setPage(1); }}
                  />
                )}
              </div>
            </div>
        </CardBody>
        </Card>

        {/* 右侧浮动工具列（桌面端）：可拖动位置，点击手柄收起或展开 */}
        {!isMobile && (
          <div
            ref={railRef}
            className={`forward-rail ${railExpanded ? '' : 'forward-rail-collapsed'}`}
            style={railPos ? { left: railPos.x, top: railPos.y, right: 'auto', bottom: 'auto' } : undefined}
          >
            <button
              type="button"
              className={railPos && railPos.x < 24 ? "rail-drag-handle rail-handle-right" : "rail-drag-handle"}
              aria-controls={railPanelId}
              aria-expanded={railExpanded}
              aria-label={railExpanded ? tr("收起工具栏") : tr("展开工具栏")}
              title={railExpanded ? tr("拖动调整位置 / 点击收起") : tr("拖动调整位置 / 点击展开工具栏")}
              onPointerDown={handleRailDragStart}
              onPointerMove={handleRailDragMove}
              onPointerUp={handleRailDragEnd}
              onLostPointerCapture={event => {
                if (railDragRef.current?.pointerId === event.pointerId) railDragRef.current = null;
              }}
              onClick={event => { if (event.detail === 0) setRailExpanded(open => !open); }}
            >
              <DragGripIcon />
            </button>
            <Collapse id={railPanelId} isOpen={railExpanded}>
              <div className="rail-actions">
                <RailButton icon={<IconGroup />} label={tr("分组")} onPress={() => setGroupManageModalOpen(true)} />
                <RailButton icon={<IconAddSingle />} label={tr("单条")} onPress={handleAdd} />
                <RailButton icon={<IconImport />} label={tr("批量")} onPress={handleImport} />
                <RailButton icon={<IconExport />} label={tr("导出")} onPress={handleExport} disabled={selectedIds.length === 0} />
                <RailButton icon={<IconToggle />} label={tr("切换")} onPress={() => handleBatchServiceChange()} disabled={batchActionsDisabled} />
                <RailButton icon={<IconFlow />} label={tr("流量")} onPress={handleBatchClearFlow} disabled={selectedIds.length === 0} />
                <RailButton icon={<IconPause />} label={tr("暂停")} onPress={() => handleBatchServiceChange(false)} disabled={batchActionsDisabled} />
                <RailButton icon={<IconPlay />} label={tr("启动")} onPress={() => handleBatchServiceChange(true)} disabled={batchActionsDisabled} />
                <RailButton icon={<IconDelete />} label={tr("删除")} onPress={handleBatchDelete} disabled={batchActionsDisabled} />
              </div>
            </Collapse>
          </div>
        )}

        {/* 新增/编辑模态框 */}
        <Modal
          isOpen={modalOpen}
          onOpenChange={setModalOpen}
          classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}
          scrollBehavior="outside"
          backdrop="opaque"
          placement="center"
          hideCloseButton
        >
          <ModalContent>
            {(onClose) => (
              <>
                <ModalHeader>{isEdit ? tr("编辑规则") : tr("添加规则")}</ModalHeader>
                <ModalBody className="py-0">
                  <div className="dialog-form flex flex-col gap-4">
                    <div>
                      <div className="mb-1 flex items-center gap-x-8 text-sm">
                        <label htmlFor="forward-rule-name" className="font-semibold">{tr("名称")}</label>
                        {showRuleRoute && (
                          <button
                            type="button"
                            className="inline-flex items-center gap-1 rounded-sm text-primary hover:underline focus-visible:underline outline-none! [-webkit-tap-highlight-color:transparent]"
                            aria-label={entryMode === 'device' ? tr("切换为隧道转发") : tr("切换为入口 / 出口")}
                            onClick={() => setEntryMode(mode => mode === 'device' ? 'tunnel' : 'device')}
                          >
                            <SwapOutlined className="size-3.5" />
                            {entryMode === 'device' ? tr("入口 / 出口") : tr("隧道转发")}
                          </button>
                        )}
                      </div>
                      <Input
                        id="forward-rule-name"
                        autoComplete="off"
                        size="sm"
                        value={form.name}
                        onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                        isInvalid={!!errors.name}
                        errorMessage={errors.name}
                        variant="bordered"
                      />
                    </div>

                    {/* 切换转发方式时，按 key 重新挂载，播放淡入 + 轻微上移的过渡 */}
                    <div key={visibleEntryMode} className="mode-swap-in">
                      {visibleEntryMode === 'device' ? (
                        <>
                          <Select
                            size="sm"
                            labelPlacement="outside-top"
                            label={tr("入口")}
                            placeholder={tr("请选择入口")}
                            listboxProps={{ emptyContent: <EmptyState compact text={showRuleRoute ? tr("暂无节点") : accessReason} /> }}
                            selectedKeys={entryGroup ? [entryGroup.id.toString()] : []}
                            onSelectionChange={(keys) => {
                              const selectedKey = Array.from(keys)[0] as string;
                              // 入口被清空时，出口选择会被隐藏，同时清掉已选的出口，避免提交隐藏的值
                              const nextInId = selectedKey ? parseInt(selectedKey) : null;
                              const nextEntry = ruleDeviceGroups.find(g => g.id === nextInId);
                              // 换入口后，已选出口若不在新入口的限制出口内，同样清掉
                              setForm(prev => ({ ...prev, inDeviceGroupId: nextInId, ...(nextInId && (prev.outDeviceGroupId == null || (getDirectMode(nextEntry) !== 2 && isPairAllowed(nextEntry, ruleDeviceGroups.find(g => g.id === prev.outDeviceGroupId)))) ? {} : { outDeviceGroupId: null }) }));
                            }}
                            isInvalid={!!errors.inDeviceGroupId}
                            errorMessage={errors.inDeviceGroupId}
                            variant="bordered"
                            renderValue={(items) => items.map((item) => <div key={item.key}>{item.rendered}</div>)}
                          >
                            {ruleDeviceGroups.filter((group) => {
                              const direction = group.direction || 'inbound';
                              return direction === 'inbound' || direction === 'both';
                            }).map((group) => (
                              <SelectItem key={group.id.toString()} textValue={group.name}>
                                <div className="flex items-center gap-1.5 flex-wrap">
                                  <span className="font-medium">{group.name}</span>
                                  <RuleTag color={deviceStatusTag(group).color}>{deviceStatusTag(group).text}</RuleTag>
                                  <RuleTag color="success">{tr("倍率")} {group.ratio ?? 0}</RuleTag>
                                  {group.ownerUserId != null && <RuleTag color="secondary">{tr("用户自带设备")}</RuleTag>}
                                </div>
                              </SelectItem>
                            ))}
                          </Select>

                          {/* 先选择入口后才显示出口选择 */}
                          <Collapse isOpen={Boolean(entryGroup) && entryDirectMode === 2 && form.outDeviceGroupId != null} contentClassName="pt-4">
                            <p className="flex items-center gap-1.5 text-sm text-default-600">
                              <ExclamationCircleFilled className="h-3.5 w-3.5 shrink-0 text-warning" />
                              <span>{tr("规则同步后将从入口直出。")}</span>
                            </p>
                          </Collapse>
                          <Collapse isOpen={Boolean(entryGroup) && entryDirectMode !== 2} contentClassName="pt-4">
                            <Select
                              size="sm"
                              labelPlacement="outside-top"
                              label={<HelpTooltip content={tr("不选择出口时，流量将直接从入口转发至目标地址")}>{tr("出口")}</HelpTooltip>}
                              listboxProps={{ emptyContent: <EmptyState compact text={tr("暂无节点")} /> }}
                              placeholder={entryDirectMode === 0 ? tr("请选择出口") : tr("留空则为直接端口转发")}
                              disallowEmptySelection={entryDirectMode === 0}
                              isInvalid={!!errors.outDeviceGroupId}
                              errorMessage={errors.outDeviceGroupId}
                              selectedKeys={form.outDeviceGroupId ? [form.outDeviceGroupId.toString()] : []}
                              onSelectionChange={(keys) => {
                                const selectedKey = Array.from(keys)[0] as string;
                                setForm(prev => ({ ...prev, outDeviceGroupId: selectedKey ? parseInt(selectedKey) : null }));
                              }}
                              variant="bordered"
                              renderValue={(items) => items.map((item) => <div key={item.key}>{item.rendered}</div>)}
                            >
                              {ruleDeviceGroups.filter((group) => isExitGroup(group)
                                  && isPairAllowed(entryGroup, group)
                              ).map((group) => (
                                <SelectItem key={group.id.toString()} textValue={group.name}>
                                  <div className="flex items-center gap-1.5 flex-wrap">
                                    <span className="font-medium">{group.name}</span>
                                    {group.direction === 'chain' && <RuleTag color="primary">{tr("链式")} {group.chainHops?.length ?? 0} {tr("跳", group.chainHops?.length ?? 0)}</RuleTag>}
                                    <RuleTag color={deviceStatusTag(group).color}>{deviceStatusTag(group).text}</RuleTag>
                                    <RuleTag color="success">{tr("倍率")} {group.ratio ?? 0}</RuleTag>
                                    {group.ownerUserId != null && <RuleTag color="secondary">{tr("用户自带设备")}</RuleTag>}
                                  </div>
                                </SelectItem>
                              ))}
                            </Select>
                          </Collapse>
                        </>
                      ) : (
                        <Select
                          size="sm"
                          labelPlacement="outside-top"
                          label={tr("选择隧道")}
                          listboxProps={{ emptyContent: <EmptyState compact text={showRuleRoute ? tr("暂无可用隧道") : accessReason} /> }}
                          placeholder={tr("请选择关联的隧道")}
                          selectedKeys={showRuleRoute && form.tunnelId ? [form.tunnelId.toString()] : []}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string;
                            if (selectedKey) {
                              handleTunnelChange(selectedKey);
                            }
                          }}
                          isInvalid={!!errors.tunnelId}
                          errorMessage={errors.tunnelId}
                          variant="bordered"
                        >
                          {(showRuleRoute ? tunnels : []).map((tunnel) => (
                            <SelectItem key={tunnel.id} >
                              {tunnel.name}
                            </SelectItem>
                          ))}
                        </Select>
                      )}
                    </div>

                    <Input autoComplete="off"
                      size="sm"
                      labelPlacement="outside-top"
                      label={tr("监听端口")}
                      placeholder={tr("留空则随机")}
                      type="number"
                      value={form.inPort?.toString() || ''}
                      onChange={(e) => setForm(prev => ({
                        ...prev,
                        inPort: e.target.value ? parseInt(e.target.value) : null
                      }))}
                      isInvalid={!!errors.inPort}
                      errorMessage={errors.inPort}
                      variant="bordered"
                      description={
                        showRuleRoute && selectedTunnel && selectedTunnel.inNodePortSta && selectedTunnel.inNodePortEnd
                          ? tr("允许范围: {0}-{1}", selectedTunnel.inNodePortSta, selectedTunnel.inNodePortEnd)
                          : undefined
                      }
                    />

                    <Textarea autoComplete="off"
                      size="sm"
                      labelPlacement="outside-top"
                      label={tr("目标地址")}
                      placeholder={tr("一行一个，空行会被忽略，格式如下：\n\n1.2.3.4:5678\n[2001::]:80\nexample.com:443")}
                      value={form.remoteAddr}
                      onChange={(e) => updateRemoteAddresses(e.target.value)}
                      isInvalid={!!errors.remoteAddr}
                      errorMessage={errors.remoteAddr}
                      variant="bordered"
                      disableAutosize
                      rows={5}
                      classNames={{
                        inputWrapper: "p-0",
                        input: "h-[118px] min-h-[calc(2rem-2px)] resize-y px-3 py-1 text-sm leading-[22px]",
                      }}
                    />

                    <div className="overflow-hidden rounded-lg border border-default-300">
                      <button
                        type="button"
                        aria-expanded={advancedOpen}
                        aria-controls={advancedPanelId}
                        onClick={() => setAdvancedOpen(open => !open)}
                        className="settings-disclosure-trigger flex min-h-[46px] w-full cursor-pointer items-center gap-2 bg-default-100 px-4 text-left text-sm font-medium focus-visible:outline-offset-[-3px]"
                      >
                        <RightOutlined aria-hidden="true" className="size-3 shrink-0" />
                        {tr("高级选项")}
                      </button>
                      <Collapse id={advancedPanelId} isOpen={advancedOpen}>
                        <div className="space-y-4 border-t border-default-300 bg-content1 p-4 dark:bg-[#141414]">
                          <div>
                            <Select
                              size="sm"
                              labelPlacement="outside-top"
                              label={<HelpTooltip content={tr("多个目标地址时，决定新连接转发到哪一个\n随机/轮询：可设权重\nip_hash：同一来源 IP 固定落到同一目标\n最小连接数：选当前连接最少的\n故障转移：优先第一个，失败才切换")}>{tr("负载均衡策略")}</HelpTooltip>}
                              placeholder={tr("请选择负载均衡策略")}
                              selectedKeys={[form.strategy]}
                              onSelectionChange={(keys) => {
                                const selectedKey = Array.from(keys)[0] as string;
                                setForm(prev => ({ ...prev, strategy: selectedKey }));
                              }}
                              variant="bordered"
                              isDisabled={getAddressCount(form.remoteAddr) <= 1}
                              description={getAddressCount(form.remoteAddr) <= 1 ? (
                                <span className="inline-flex items-center gap-1">
                                  <InfoCircleOutlined />
                                  {tr("目标地址填写两个或以上时才可选择")}
                                </span>
                              ) : undefined}
                            >
                              <SelectItem key="rand" textValue={tr("随机")}>{tr("随机")}</SelectItem>
                              <SelectItem key="round" textValue={tr("轮询")}>{tr("轮询")}</SelectItem>
                              <SelectItem key="hash" textValue="ip_hash">ip_hash</SelectItem>
                              <SelectItem key="leastconn" textValue={tr("最小连接数")}>{tr("最小连接数")}</SelectItem>
                              <SelectItem key="fifo" textValue={tr("故障转移")}>{tr("故障转移")}</SelectItem>
                            </Select>

                            <Collapse isOpen={getAddressCount(form.remoteAddr) > 1 && strategySupportsWeights(form.strategy)} contentClassName="pt-4">
                              <div>
                                <FieldLabel tip={tr("按权重比例分配流量：权重越大分到的流量越多，例如 3 和 1 表示 3:1。不填或为 1 表示平均分配")}>{tr("目标地址权重")}</FieldLabel>
                                <div className="space-y-2">
                                  {form.remoteAddr.split('\n').map(addr => addr.trim()).filter(addr => addr).map((addr, index, list) => (
                                    <div key={`${addr}-${index}`} className="flex items-center gap-3">
                                      <span className="flex-1 min-w-0 truncate font-mono text-xs text-default-600" title={addr}>{addr}</span>
                                      <Input
                                        aria-label={tr("{0} 的权重", addr)} autoComplete="off" size="sm" variant="bordered" type="number" min={1}
                                        className="w-24 flex-shrink-0"
                                        value={String(weightAt(form.weights, index))}
                                        onChange={(e) => updateWeight(index, list.length, parseInt(e.target.value, 10))}
                                      />
                                    </div>
                                  ))}
                                </div>
                              </div>
                            </Collapse>
                          </div>

                          {showRuleRoute && (
                            <>
                              <Select
                                size="sm"
                                labelPlacement="outside-top"
                                label={<HelpTooltip content={tr("入口节点需为 1.2.9 或以上。开启后，TCP 客户端必须发送 Proxy 头才能连接。")}>{tr("接受 Proxy Protocol")}</HelpTooltip>}
                                selectedKeys={[String(form.acceptProxyProtocol)]}
                                onSelectionChange={(keys) => {
                                  const selectedKey = Array.from(keys)[0] as string;
                                  setForm(prev => ({ ...prev, acceptProxyProtocol: parseInt(selectedKey) }));
                                }}
                                variant="bordered"
                              >
                                <SelectItem key="0">{tr("关闭")}</SelectItem>
                                <SelectItem key="1">{tr("开启 (TCP)")}</SelectItem>
                              </Select>

                              <Select
                                size="sm"
                                labelPlacement="outside-top"
                                label={<HelpTooltip content={tr("转发目标必须支持读取 Proxy 头。v2 (TCP+UDP) 还要求入口节点版本为 1.2.9 或以上。")}>{tr("发送 Proxy Protocol")}</HelpTooltip>}
                                selectedKeys={[String(form.sendProxyProtocol)]}
                                onSelectionChange={(keys) => {
                                  const selectedKey = Array.from(keys)[0] as string;
                                  setForm(prev => ({ ...prev, sendProxyProtocol: parseInt(selectedKey) }));
                                }}
                                variant="bordered"
                              >
                                <SelectItem key="0">{tr("关闭")}</SelectItem>
                                <SelectItem key="1">v1 (TCP)</SelectItem>
                                <SelectItem key="3">v2 (TCP+UDP)</SelectItem>
                                <SelectItem key="2">v2 (TCP)</SelectItem>
                              </Select>
                            </>
                          )}

                          <div>
                            <FieldLabel tip={tr("该规则的最大速率，0 为不限速（与套餐/用户限速取较严格值，不同规则的限速可叠加）")}>{tr("规则限速")}</FieldLabel>
                            <UnitField unit="Mbps">
                              <Input autoComplete="off"
                                aria-label={tr("规则限速")}
                                size="sm"
                                type="number"
                                min={0}
                                value={form.speedLimit.toString()}
                                onChange={(e) => setForm(prev => ({ ...prev, speedLimit: Math.max(0, parseInt(e.target.value) || 0) }))}
                                variant="bordered"
                                classNames={{ inputWrapper: "rounded-r-none" }}
                              />
                            </UnitField>
                          </div>

                          <Input autoComplete="off"
                            size="sm"
                            labelPlacement="outside-top"
                            label={<HelpTooltip content={tr("单个 IP 的最大并发连接数，0 为不限制")}>{tr("IP 限制")}</HelpTooltip>}
                            type="number"
                            min={0}
                            value={form.ipLimit.toString()}
                            onChange={(e) => setForm(prev => ({ ...prev, ipLimit: Math.max(0, parseInt(e.target.value) || 0) }))}
                            variant="bordered"
                          />

                          <Input autoComplete="off"
                            size="sm"
                            labelPlacement="outside-top"
                            label={<HelpTooltip content={tr("该规则的总并发连接数，0 为不限制")}>{tr("连接数限制")}</HelpTooltip>}
                            type="number"
                            min={0}
                            value={form.connLimit.toString()}
                            onChange={(e) => setForm(prev => ({ ...prev, connLimit: Math.max(0, parseInt(e.target.value) || 0) }))}
                            variant="bordered"
                          />
                          {showRuleRoute && (
                            <Input autoComplete="off"
                              size="sm"
                              labelPlacement="outside-top"
                              label={<HelpTooltip content={tr("用于多IP服务器指定使用那个IP请求远程地址，不懂的默认为空就行")}>{tr("出口网卡名或IP")}</HelpTooltip>}
                              placeholder={tr("请输入出口网卡名或IP")}
                              value={form.interfaceName}
                              onChange={(e) => setForm(prev => ({ ...prev, interfaceName: e.target.value }))}
                              isInvalid={!!errors.interfaceName}
                              errorMessage={errors.interfaceName}
                              variant="bordered"
                            />
                          )}

                          <Select
                            size="sm"
                            labelPlacement="outside-top"
                            label={tr("所属分组")}
                            placeholder={tr("未分组")}
                            listboxProps={{ emptyContent: <EmptyState compact text={tr("暂无所属分组")} /> }}
                            selectedKeys={form.groupId ? [form.groupId.toString()] : []}
                            onSelectionChange={(keys) => {
                              const selectedKey = Array.from(keys)[0] as string;
                              setForm(prev => ({ ...prev, groupId: selectedKey ? parseInt(selectedKey) : null }));
                            }}
                            variant="bordered"
                          >
                            {scopedForwardGroups.map(group => (
                              <SelectItem key={group.id.toString()}>{group.name}</SelectItem>
                            ))}
                          </Select>
                        </div>
                      </Collapse>
                    </div>
                  </div>
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>
                    {tr("取消")}
                  </Button>
                  <Button
                    size="sm"
                    color="primary" className="dialog-btn"
                    isDisabled={!showRuleRoute}
                    onPress={handleSubmit}
                    isLoading={submitLoading}
                  >
                    {isEdit ? tr("保存") : tr("确定")}
                  </Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>

        {/* 高级编辑：JSON 编辑单条规则 */}
        <Modal isOpen={jsonTarget !== null} onOpenChange={(open) => { if (!open) setJsonTarget(null); }} size="lg" scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "max-w-[520px]" }}>
          <ModalContent>
            {(onClose) => (
              <>
                <ModalHeader>{jsonTarget?.name} (#{jsonTarget?.id})</ModalHeader>
                <ModalBody className="py-0">
                  <JsonEditor ariaLabel={tr("规则 JSON 配置")} value={jsonText} onChange={(value) => {
                    jsonDraftVersion.current++;
                    setJsonText(value);
                  }} />
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                  <Button size="sm" color="primary" className="dialog-btn" isLoading={jsonLoading} onPress={submitJsonEdit}>{tr("确定")}</Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>

        {/* 删除确认模态框 */}
        <ConfirmDialog
          isOpen={deleteModalOpen}
          onOpenChange={setDeleteModalOpen}
          title={tr("删除规则")}
          message={<>{tr("你确定要删除")} {forwardToDelete?.name} (#{forwardToDelete?.id}{tr(") 吗？")}</>}
          confirmText={tr("确定")}
          onConfirm={confirmDelete}
          loading={deleteLoading}
        />

        <ConfirmDialog
          isOpen={clearFlowOpen}
          onOpenChange={setClearFlowOpen}
          title={tr("重置规则流量")}
          message={<>{tr("你确定要重置选中的")} <strong>{selectedIds.length} {tr("条规则", selectedIds.length)}</strong>{tr("的已用流量吗？")}</>}
          onConfirm={confirmClearFlow}
          loading={clearFlowLoading}
        />

        <ConfirmDialog
          isOpen={batchDeleteOpen}
          onOpenChange={setBatchDeleteOpen}
          title={tr("删除规则")}
          message={<>{tr("你确定要删除选中的")} {selectedIds.length} {tr("条规则吗？", selectedIds.length)}</>}
          confirmText={tr("确定")}
          confirmDisabled={batchBusy}
          onConfirm={confirmBatchDelete}
        />

        {/* 地址列表弹窗 */}
        <Modal isOpen={addressModalOpen} onClose={() => setAddressModalOpen(false)} size="lg" scrollBehavior="outside" backdrop="opaque" placement="center">
          <ModalContent>
            <ModalHeader>{addressModalTitle}</ModalHeader>
            <ModalBody className="pb-6">
              <div className="mb-4 text-right">
                <Button size="sm" onClick={copyAllAddresses}>
                  {tr("复制")}
                </Button>
              </div>
              
              <div className="space-y-2 max-h-60 overflow-y-auto">
                {addressList.map((item) => (
                  <div key={item.id} className="flex justify-between items-center p-3 border border-default-200 dark:border-default-100 rounded-lg">
                    <code className="text-sm flex-1 mr-3 text-foreground">{item.address}</code>
                    <Button
                      size="sm"
                      variant="light"
                      isLoading={item.copying}
                      onClick={() => copyAddress(item)}
                    >
                      {tr("复制")}
                    </Button>
                  </div>
                ))}
              </div>
            </ModalBody>
          </ModalContent>
        </Modal>

        {/* 批量导入：标题旁 ⇋ 切换按入口 / 出口设备组或按隧道；批量规则和 JSON 设置输入框可拖动右下角调整高度 */}
        <Modal
          isOpen={importModalOpen}
          onOpenChange={(open) => { if (!open && !importLoading) setImportModalOpen(false); }}
          isDismissable={!importLoading}
          isKeyboardDismissDisabled={importLoading}
          scrollBehavior="outside"
          backdrop="opaque"
          placement="center"
          hideCloseButton
          classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}
        >
          <ModalContent>
            {(onClose) => {
              const importEntry = importDeviceGroups.find(g => g.id === importInGroupId);
              const importDirectMode = getDirectMode(importEntry);
              return (
              <>
                <ModalHeader className="flex items-center gap-1.5">
                  {tr("批量导入")}
                  {/* 切换按钮不要悬停 / 点击时的灰色底和聚焦外框，只变图标颜色 */}
                  {accessReason === null && (
                    <button type="button" title={importMode === 'device' ? tr("切换为导入到隧道") : tr("切换为导入到入口 / 出口")} aria-label={importMode === 'device' ? tr("切换为导入到隧道") : tr("切换为导入到入口 / 出口")}
                      className="inline-flex items-center justify-center w-6 h-6 text-default-500 hover:text-foreground transition-colors outline-none! focus-visible:text-foreground active:bg-transparent [-webkit-tap-highlight-color:transparent]"
                      onClick={() => setImportMode(m => m === 'device' ? 'tunnel' : 'device')}>
                      <SwapOutlined className={`w-3.5 h-3.5 flex-shrink-0 transition-transform duration-300 ease-in-out motion-reduce:transition-none ${importMode === 'tunnel' ? 'rotate-180' : ''}`} />
                    </button>
                  )}
                </ModalHeader>
                <ModalBody className="py-0">
                  <div className="dialog-form flex flex-col gap-4">
                    {/* 切换转发方式时，按 key 重新挂载，播放淡入 + 轻微上移的过渡 */}
                    <div key={visibleImportMode} className="mode-swap-in">
                      {visibleImportMode === 'device' ? (
                        <>
                          <Select listboxProps={{ emptyContent: <EmptyState compact text={accessReason ?? tr("暂无节点")} /> }} labelPlacement="outside-top"
                            size="sm"
                            label={tr("入口")}
                            placeholder={tr("请选择入口")}
                            selectedKeys={importEntry ? [importEntry.id.toString()] : []}
                            onSelectionChange={(keys) => {
                              const selectedKey = Array.from(keys)[0] as string;
                              const id = selectedKey ? parseInt(selectedKey) : null;
                              const entry = importDeviceGroups.find(g => g.id === id);
                              setImportInGroupId(id);
                              // 换入口后，已选出口若不在新入口允许范围内则清掉
                              setImportOutGroupId(prev => (id && prev != null && getDirectMode(entry) !== 2 && isPairAllowed(entry, importDeviceGroups.find(g => g.id === prev))) ? prev : null);
                            }}
                            variant="bordered"
                          >
                            {importDeviceGroups.filter(g => (g.direction || 'inbound') === 'inbound' || g.direction === 'both').map((group) => (
                              <SelectItem key={group.id.toString()} textValue={group.name}>{group.name}</SelectItem>
                            ))}
                          </Select>
                          <Collapse isOpen={Boolean(importEntry) && importDirectMode !== 2} contentClassName="pt-3">
                            <Select listboxProps={{ emptyContent: <EmptyState compact text={tr("暂无节点")} /> }} labelPlacement="outside-top"
                              size="sm"
                              label={tr("出口")}
                              placeholder={importDirectMode === 0 ? tr("请选择出口") : tr("留空则为直接端口转发")}
                              selectedKeys={importOutGroupId ? [importOutGroupId.toString()] : []}
                              onSelectionChange={(keys) => {
                                const selectedKey = Array.from(keys)[0] as string;
                                setImportOutGroupId(selectedKey ? parseInt(selectedKey) : null);
                              }}
                              variant="bordered"
                            >
                              {importDeviceGroups.filter(g => isExitGroup(g) && isPairAllowed(importEntry, g)).map((group) => (
                                <SelectItem key={group.id.toString()} textValue={group.name}>{group.name}</SelectItem>
                              ))}
                            </Select>
                          </Collapse>
                        </>
                      ) : (
                        <Select listboxProps={{ emptyContent: <EmptyState compact text={accessReason ?? tr("暂无可用隧道")} /> }} labelPlacement="outside-top"
                          size="sm"
                          label={tr("隧道")}
                          selectedKeys={accessReason === null && selectedTunnelForImport ? [selectedTunnelForImport.toString()] : []}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string;
                            setSelectedTunnelForImport(selectedKey ? parseInt(selectedKey) : null);
                          }}
                          variant="bordered"
                        >
                          {(accessReason === null ? tunnels : []).map((tunnel) => (
                            <SelectItem key={tunnel.id.toString()} textValue={tunnel.name}>{tunnel.name}</SelectItem>
                          ))}
                        </Select>
                      )}
                    </div>

                    <Textarea labelPlacement="outside-top" size="sm" autoComplete="off" variant="bordered" disableAutosize rows={6}
                      label={tr("批量规则")}
                      placeholder={accessReason !== null ? tr("一行一条规则") : tr("一行一个，空行会被忽略。支持两种格式：\n{\"dest\":[\"test.com:20000\"],\"listen_port\":46267,\"name\":\"test\"}\n目标地址|规则名|入口端口\n入口端口留空自动分配，多个目标地址用逗号分隔")}
                      value={importData}
                      onChange={(e) => setImportData(e.target.value)}
                      classNames={{
                        inputWrapper: "p-0",
                        input: "h-[120px] min-h-[calc(2rem-2px)] resize-y px-2 py-1 font-mono text-xs placeholder:font-sans",
                      }}
                    />

                    <div className="rounded-md border border-default-300 overflow-hidden">
                      <button type="button" aria-expanded={importJsonOpen} aria-controls={importJsonPanelId} onClick={() => setImportJsonOpen(open => !open)}
                        className="flex w-full cursor-pointer items-center gap-2 bg-default-100 px-4 py-2.5 text-left text-sm font-semibold text-foreground focus-visible:outline-offset-[-3px]">
                        <RightOutlined aria-hidden="true" className="size-3 shrink-0" />
                        {tr("JSON 设置")}
                      </button>
                      <Collapse id={importJsonPanelId} isOpen={importJsonOpen}>
                        <div className="p-4 border-t border-default-300">
                          <Textarea size="sm" autoComplete="off" variant="bordered" disableAutosize rows={6}
                            aria-label={tr("JSON 设置")}
                            placeholder={tr("用于补充每行未填写的设置。\n例如：{\"strategy\": \"round\", \"speedLimit\": 1}")}
                            value={importJson}
                            onChange={(e) => setImportJson(e.target.value)}
                            classNames={{
                              inputWrapper: "p-0",
                              input: "h-[136px] min-h-[calc(2rem-2px)] resize-y px-2 py-1 font-mono text-xs placeholder:font-sans",
                            }}
                          />
                        </div>
                      </Collapse>
                    </div>

                    {importResults.length > 0 && (
                      <div>
                        <div className="flex items-center justify-between mb-1">
                          <span className="text-sm font-semibold text-foreground">{tr("导入结果")}</span>
                          <span className="text-xs text-default-500">
                            {tr("已创建")} {importResults.filter(r => r.success).length} {tr("/ 共")} {importResults.length}
                          </span>
                        </div>
                        <TerminalBox className="max-h-40 overflow-y-auto">
                          {importResults.map((result, index) => (
                            <div key={index} className={result.success ? TERM_TEXT : TERM_ERR}>
                              {result.success ? tr("成功") : tr("失败")} {result.line}{`: ${result.message}`}
                            </div>
                          ))}
                        </TerminalBox>
                      </div>
                    )}
                  </div>
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" variant="bordered" className="dialog-btn" isDisabled={importLoading} onPress={onClose}>{tr("关闭")}</Button>
                  <Button size="sm" color="primary" className="dialog-btn" isLoading={importLoading}
                    isDisabled={accessReason !== null || !importData.trim() || (importMode === 'tunnel' ? !selectedTunnelForImport : !importInGroupId)}
                    onPress={executeImport}>{importResults.length > 0 ? tr("重试未完成规则") : tr("确定")}</Button>
                </ModalFooter>
              </>
              );
            }}
          </ModalContent>
        </Modal>

        <DiagnosisResultDialog
          isOpen={diagnosisModalOpen}
          onOpenChange={open => {
            if (!open) diagnosisRequestId.current++;
            setDiagnosisModalOpen(open);
          }}
          title={tr("诊断结果{0}", currentDiagnosisForward ? ` (#${currentDiagnosisForward.id})` : '')}
        >
          {diagnosisLoading ? (
            <EmptyState loading className="py-16" />
          ) : diagnosisResult ? (
            (() => {
              // 没有结果的一段也显示规则的入口 / 出口设备组卡片（名称 + GID，内容「无数据」）；旧版隧道模式的规则没有设备组，入口显示隧道名
              const inGroup = findDeviceGroup(currentDiagnosisForward?.inDeviceGroupId);
              const outGroup = findDeviceGroup(currentDiagnosisForward?.outDeviceGroupId);
              const inboundResults = diagnosisResult.results.filter(r => r.leg !== 'outbound');
              const outboundResults = diagnosisResult.results.filter(r => r.leg === 'outbound');
              const inPlaceholder = inGroup
                ? { name: inGroup.name, groupId: inGroup.id }
                : (currentDiagnosisForward?.tunnelName ? { name: currentDiagnosisForward.tunnelName } : undefined);
              return (
                <div className="space-y-5">
                  <DiagnosisLeg title={tr("入口诊断 (Inbound)")} results={inboundResults} emptyText={tr("无数据")} placeholder={inPlaceholder} resolveGroupName={(id) => findDeviceGroup(id)?.name} />
                  {(outboundResults.length > 0 || outGroup) && (
                    <DiagnosisLeg title={tr("出口诊断 (Outbounds)")} results={outboundResults} emptyText={tr("无数据")} placeholder={outGroup ? { name: outGroup.name, groupId: outGroup.id } : undefined} resolveGroupName={(id) => findDeviceGroup(id)?.name} />
                  )}
                  <DiagnosisPanelFeedback stats={diagnosisResult.dispatchStats} />
                </div>
              );
            })()
          ) : (
            <EmptyState />
          )}
        </DiagnosisResultDialog>

        {/* 搜索规则模态框 */}
        <RuleSearchModal
          isOpen={searchModalOpen}
          onOpenChange={setSearchModalOpen}
          title={tr("搜索规则")}
          filters={searchFilters}
          deviceGroups={deviceGroups}
          onConfirm={(filters) => { setSearchFilters(filters); setPage(1); setSearchModalOpen(false); }}
        />

        {/* 统计数据模态框 */}
        <Modal
          hideCloseButton
          isOpen={statsModalOpen}
          onOpenChange={setStatsModalOpen}
          classNames={{
            base: "notice-dialog",
            body: "notice-body",
            backdrop: "dark:bg-black/[0.45]",
          }}
          scrollBehavior="inside"
          placement="center"
          backdrop="opaque"
        >
          <ModalContent>
            {(onClose) => (
              <>
                <NoticeHeader>{tr("统计数据, 流量不计倍率。")}</NoticeHeader>
                <ModalBody>
                  {dailyFlowLoading ? (
                    <EmptyState loading className="h-[86px]" />
                  ) : (
                    <div className="space-y-3.5 py-3.5">
                      <p>{tr("今日流量:")} {formatFlow(dailyFlow?.today)}</p>
                      <p>{tr("昨日流量:")} {formatFlow(dailyFlow?.yesterday)}</p>
                    </div>
                  )}
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" color="primary" onPress={onClose}>{tr("知道了")}</Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>

        <GroupManageDrawer
          isOpen={groupManageModalOpen}
          onOpenChange={(open) => {
            setGroupManageModalOpen(open);
            if (!open) {
              setGroupNameInput('');
              setGroupEditingId(null);
            }
          }}
          groups={scopedForwardGroups}
          count={(group) => group.ruleCount}
          nameInput={groupNameInput}
          onNameInputChange={setGroupNameInput}
          editing={!!groupEditingId}
          onCancelEdit={() => { setGroupEditingId(null); setGroupNameInput(''); }}
          onSubmit={handleCreateGroup}
          submitting={groupSubmitLoading}
          onEdit={handleEditGroupStart}
          onDelete={handleDeleteGroup}
        />
      </div>

  );
} 
