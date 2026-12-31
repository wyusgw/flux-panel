import { saveShortcut } from "@/utils/save-shortcut";
import { tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { AddressTextarea } from "@/components/address-textarea";
import { DirectForwardSelect } from "@/components/direct-forward-select";
import { GroupManageDrawer } from "@/components/group-manage-drawer";
import { Chip } from "@heroui/chip";
import type { Selection } from "@react-types/shared";
import { StepNumberInput } from "@/components/step-number-input";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { OfflineDeploymentDialog } from "@/components/offline-deployment-dialog";
import type { OfflineDownloadUrls } from "@/components/offline-deployment-downloads";
import { TipButton } from "@/components/tip-button";
import { Collapse } from "@/components/collapse";
import { FireOutlined, FolderAddOutlined, SyncOutlined, CopyOutlined, DisconnectOutlined, EditFilled, InboxOutlined, InfoCircleOutlined, PlusOutlined, SettingOutlined } from "@/components/ant-icons";
import { AdvancedJsonDialog, useAdvancedJson } from "@/components/advanced-json-dialog";
import { useState, useEffect, useId, useRef } from "react";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Textarea } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import { deviceDeletionWarning } from "@/utils/cleanup";
import { formatFlow } from "@/utils/format-flow";
import { showApiFailure, showErrorDialog } from "@/components/error-dialog";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import { DropdownMenu, DropdownItem, DropdownSection } from "@heroui/dropdown";
import { HoverDropdown } from "@/components/hover-dropdown";
import { Switch } from "@heroui/switch";
import toast from 'react-hot-toast';
import { copyCommand, copyDockCommand } from '@/utils/copy-command';
import { formatPortRange, parsePortRange, PORT_RANGE_ERROR, PORT_RANGE_HELP } from '@/utils/port-range';

import {
  type DeviceCategory, listDeviceCategories, createDeviceCategory, updateDeviceCategory, deleteDeviceCategory,
  createDeviceGroup,
  createDeviceGroupWithNode,
  getDeviceGroupList,
  updateDeviceGroup,
  updateDeviceGroupWithNode,
  deleteDeviceGroup,
  batchDeleteDeviceGroups,
  clearDeviceGroupFlow,
  reorderDeviceGroups,
  getNodeList,
  updateNode,
  deleteNode,
  getUserGroupList,
  getNodeGroupList,
  getNodeInstallCommand,
  resetNodeSecret
} from "@/api";
import { EditIcon, DeleteIcon } from "@/components/icons";
import { HelpTooltip } from "@/components/help-tooltip";
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";

const DeviceSettingIcon = () => <SettingOutlined />;

const KeyIcon = () => <DisconnectOutlined />;

interface ChainHopItem {
  hopOrder: number;
  targetDeviceGroupId: number;
  mux: boolean;
  targetName?: string;
  targetNodeName?: string | null;
}

interface DeviceGroupItem {
  categoryId?: number;
  id: number;
  name: string;
  nodeId: number | null;
  nodeName?: string | null;
  usedFlow?: number;
  /** 绑定设备的摘要（列表接口返回），status 为 1 表示在线 */
  node?: { status?: number } | null;
  userGroupIds: number[];
  ratio: number;
  hideInProbe: number;
  direction?: 'inbound' | 'outbound' | 'monitor' | 'both' | 'chain';
  protocol?: string;
  remark?: string;
  allowedOutGroupIds?: string | null;
  allowedInGroupIds?: string | null;
  failoverGroupId?: number | null;
  udpSourceInOut?: boolean;
  directForwardMode?: number;
  sort?: number;
  chainHops?: ChainHopItem[];
}

interface NodeItem {
  id: number;
  name: string;
  ip?: string;
  portSta?: number;
  portEnd?: number;
  portRanges?: string;
  http?: number;
  tls?: number;
  socks?: number;
  ss?: number;
  proxy?: string;
}

interface UserGroupItem {
  id: number;
  name: string;
}

interface InstallInfo {
  commandAuto: string;
  commandOverseas: string;
  addr: string;
  secret: string;
  offlineCommand: string;
  downloadUrls: OfflineDownloadUrls;
}

interface ChainHopForm {
  targetDeviceGroupId: number | null;
  mux: boolean;
}

interface NodeGroupOption {
  id: number;
  name: string | null;
  nodeIds: number[];
}

interface DeviceGroupForm {
  // 只有用户主动修改才提交，避免其他编辑覆盖节点已有的分组。
  nodeGroupIds?: number[];
  categoryId: number;
  id?: number;
  name: string;
  nodeId: number | null;
  entryIps: string[];
  portRange: string;
  userGroupIds: number[];
  ratio: number;
  hideInProbe: number;
  direction: 'inbound' | 'outbound' | 'monitor' | 'both' | 'chain';
  protocol: string;
  remark: string;
  allowedOutGroupIds: string;
  allowedInGroupIds: string;
  failoverGroupId: number;
  udpSourceInOut: boolean;
  directForwardMode: number;
  chainHops: ChainHopForm[];
}

const MAX_CHAIN_HOPS = 3;

// 设备状态小标签（与转发规则列表的标签同一样式）：没有绑定设备显示「无设备」，否则按设备是否在线显示「在线」/「离线」
const DEVICE_TAG_STYLES = {
  success: 'text-success border-success/40 bg-success/10',
  danger: 'text-danger border-danger/40 bg-danger/10',
};
const deviceStatusOf = (group: DeviceGroupItem): { text: string; color: keyof typeof DEVICE_TAG_STYLES } => {
  if (!group.nodeId || !group.node) return { text: tr("无设备"), color: 'danger' };
  return group.node.status === 1 ? { text: tr("在线"), color: 'success' } : { text: tr("离线"), color: 'danger' };
};
const DeviceStatusTag = ({ group }: { group: DeviceGroupItem }) => {
  const status = deviceStatusOf(group);
  return <span className={`inline-flex items-center h-5 px-1.5 rounded border text-xs leading-none whitespace-nowrap ${DEVICE_TAG_STYLES[status.color]}`}>{status.text}</span>;
};

// 入口 IP/域名 存进后端时是逗号拼接的单个字符串（跟转发规则的目标地址是同一套约定），
// 这里负责跟表单里"一行一个输入框"的字符串数组互相转换
const parseEntryIps = (value?: string | null): string[] => {
  const parts = (value || '').split(',').map(s => s.trim()).filter(Boolean);
  return parts.length > 0 ? parts : [''];
};
const joinEntryIps = (values: string[]): string => values.map(v => v.trim()).filter(Boolean).join(',');

function ConnectionAddress({ address }: { address: string }) {
  const text = useRef<HTMLSpanElement>(null);
  const [truncated, setTruncated] = useState(false);

  useEffect(() => {
    const el = text.current;
    if (!el) return;
    const observer = new ResizeObserver(() => setTruncated(el.scrollWidth > el.clientWidth));
    observer.observe(el);
    return () => observer.disconnect();
  }, [address]);

  return (
    <div className="max-w-64 max-md:flex max-md:items-center max-md:gap-1">
      <span ref={text} className="block [overflow-wrap:anywhere] max-md:max-w-[min(45vw,12rem)] max-md:truncate">{address}</span>
      {truncated && <HelpTooltip content={address} />}
    </div>
  );
}

const renderConnectionAddresses = (node?: NodeItem) =>
  parseEntryIps(node?.ip).filter(Boolean).map((address, index) =>
    <ConnectionAddress key={index} address={address} />
  );

// 限制出口 / 限制入口存进后端是英文逗号分隔的设备组 ID 字符串；下拉框用字符串集合，
// 这里只保留仍存在且类型合适的设备组，已被删除或改了类型的旧 ID 不会显示，重新改动选择后会被去掉
const idListToKeys = (value: string, groups: DeviceGroupItem[], allowed: (g: DeviceGroupItem) => boolean): string[] => {
  const valid = new Set(groups.filter(allowed).map(g => g.id.toString()));
  return value.split(',').map(s => s.trim()).filter(id => id && valid.has(id));
};

const DEFAULT_FORM: DeviceGroupForm = {
  categoryId: 0,
  name: '',
  nodeId: null,
  entryIps: [''],
  portRange: '',
  userGroupIds: [],
  ratio: 1,
  hideInProbe: 0,
  direction: 'inbound',
  protocol: '',
  remark: '',
  allowedOutGroupIds: '',
  allowedInGroupIds: '',
  failoverGroupId: 0,
  udpSourceInOut: false,
  directForwardMode: 1,
  chainHops: []
};

const ADVANCED_PROTOCOLS = ['tls', 'wss', 'tcp', 'mtls', 'mwss', 'mtcp'];
const ADVANCED_TYPES: DeviceGroupForm['direction'][] = ['inbound', 'outbound', 'monitor', 'both', 'chain'];
const isEntryType = (type: DeviceGroupForm['direction']) => type === 'inbound' || type === 'both';
const isExitType = (type: DeviceGroupForm['direction']) => type === 'outbound' || type === 'both';

/** 高级编辑里该类型可用的字段，与编辑弹窗里该类型显示的选项一一对应 */
const advancedKeysFor = (type: DeviceGroupForm['direction']): string[] => {
  const keys = ['name', 'type', 'user_groups', 'ratio', 'hide_in_probe', 'remark'];
  if (type === 'chain') return [...keys, 'hops'];
  if (type !== 'monitor') keys.push('entry_ips', 'port_range');
  if (isExitType(type)) keys.push('protocol', 'allowed_in', 'failover');
  if (isEntryType(type)) keys.push('allowed_out', 'udp_source_in_out');
  if (type === 'inbound') keys.push('direct_forward');
  return keys;
};

const csvToIds = (value: string): number[] => value.split(',').map(s => parseInt(s.trim(), 10)).filter(id => Number.isInteger(id) && id > 0);

/** 编辑表单 → 高级编辑的 JSON（只放该类型用得到的字段） */
const formToAdvancedJson = (f: DeviceGroupForm): Record<string, unknown> => {
  const json: Record<string, unknown> = {
    name: f.name,
    type: f.direction,
    user_groups: f.userGroupIds,
    ratio: f.ratio,
    hide_in_probe: f.hideInProbe,
    remark: f.remark,
  };
  if (f.direction === 'chain') {
    json.hops = f.chainHops.map(hop => ({ group: hop.targetDeviceGroupId, mux: hop.mux }));
    return json;
  }
  if (f.direction !== 'monitor') {
    json.entry_ips = f.entryIps.map(ip => ip.trim()).filter(Boolean);
    json.port_range = f.portRange;
  }
  if (isExitType(f.direction)) {
    json.protocol = f.protocol || 'tls';
    json.allowed_in = csvToIds(f.allowedInGroupIds);
    json.failover = f.failoverGroupId || 0;
  }
  if (isEntryType(f.direction)) {
    json.allowed_out = csvToIds(f.allowedOutGroupIds);
    if (f.direction === 'inbound') json.direct_forward = f.directForwardMode;
    json.udp_source_in_out = f.udpSourceInOut;
  }
  return json;
};

/**
 * 校验高级编辑的 JSON，并合并到设备组当前的编辑表单上（没写的字段保持原值）。
 * 链式出口和其它类型之间不能在这里切换（链式出口没有自己的设备），请用编辑
 */
const applyAdvancedJson = (base: DeviceGroupForm, text: string): { form?: DeviceGroupForm; error?: string } => {
  let json: any;
  try {
    json = JSON.parse(text);
  } catch (error) {
    return { error: tr("JSON 格式错误：{0}", (error as Error).message) };
  }
  if (!json || typeof json !== 'object' || Array.isArray(json)) return { error: tr("应为 JSON 对象") };

  const name = (json.name === undefined ? base.name : String(json.name ?? '')).trim();
  if (!name) return { error: tr("请输入设备组名称") };
  const type = (json.type ?? base.direction) as DeviceGroupForm['direction'];
  if (!ADVANCED_TYPES.includes(type)) return { error: tr("type 只能是 {0}", ADVANCED_TYPES.join(' / ')) };
  if ((type === 'chain') !== (base.direction === 'chain')) return { error: tr("链式出口和其它类型之间不能在高级编辑里切换，请使用编辑") };
  const allowed = advancedKeysFor(type);
  // 兼容旧版双向设备组的 JSON，忽略已移除的入口直出策略。
  if (type === 'both') delete json.direct_forward;
  const unknown = Object.keys(json).filter(key => !allowed.includes(key));
  if (unknown.length > 0) return { error: tr("不支持的字段：{0}，可用字段：{1}", unknown.join(tr("、")), allowed.join(tr("、"))) };

  const isIdList = (value: unknown) => Array.isArray(value) && value.every(id => Number.isInteger(id) && (id as number) > 0);
  for (const key of ['user_groups', 'allowed_in', 'allowed_out']) {
    if (json[key] !== undefined && !isIdList(json[key])) return { error: tr("{0} 应为设备组 / 用户组 ID 组成的数组，例如 [1, 2]", key) };
  }
  const f: DeviceGroupForm = { ...base, name, direction: type };
  if (json.user_groups !== undefined) f.userGroupIds = json.user_groups;
  if (!f.userGroupIds.length) return { error: tr("请选择用户组") };
  if (json.ratio !== undefined) {
    if (typeof json.ratio !== 'number' || json.ratio < 0) return { error: tr("ratio 应为不小于 0 的数字") };
    f.ratio = json.ratio;
  }
  if (json.hide_in_probe !== undefined) {
    if (![0, 1, 2].includes(json.hide_in_probe)) return { error: tr("hide_in_probe 只能是 0（不隐藏）、1（对非管理员隐藏）、2（对所有用户隐藏）") };
    f.hideInProbe = json.hide_in_probe;
  }
  if (json.remark !== undefined) f.remark = json.remark == null ? '' : String(json.remark);

  if (type === 'chain') {
    if (json.hops !== undefined) {
      if (!Array.isArray(json.hops) || json.hops.some((hop: any) => !hop || typeof hop !== 'object' || !Number.isInteger(hop.group) || hop.group < 1)) {
        return { error: tr("hops 应为数组，每一跳形如 {\"group\": 出口设备组ID, \"mux\": false}") };
      }
      f.chainHops = json.hops.map((hop: any) => ({ targetDeviceGroupId: hop.group, mux: !!hop.mux }));
    }
    if (f.chainHops.length === 0) return { error: tr("链式出口至少需要配置 1 跳") };
    if (f.chainHops.length > MAX_CHAIN_HOPS) return { error: tr("链式出口最多 {0} 跳", MAX_CHAIN_HOPS) };
    return { form: f };
  }

  if (json.entry_ips !== undefined) {
    const ips = Array.isArray(json.entry_ips) ? json.entry_ips : [json.entry_ips];
    f.entryIps = ips.map((ip: unknown) => String(ip).trim()).filter(Boolean);
    if (f.entryIps.length === 0) f.entryIps = [''];
  }
  if (json.port_range !== undefined) {
    if (Array.isArray(json.port_range) && !json.port_range.length) return { error: PORT_RANGE_ERROR };
    const text = json.port_range == null ? '' : String(json.port_range).trim();
    if (!parsePortRange(text)) return { error: `port_range: ${PORT_RANGE_ERROR}` };
    f.portRange = text;
  }
  if (json.protocol !== undefined) {
    const protocol = json.protocol == null ? '' : String(json.protocol).trim();
    if (protocol && !ADVANCED_PROTOCOLS.includes(protocol)) return { error: tr("protocol 只能是 {0}", ADVANCED_PROTOCOLS.join(' / ')) };
    f.protocol = protocol;
  }
  if (json.allowed_in !== undefined) f.allowedInGroupIds = json.allowed_in.join(',');
  if (json.allowed_out !== undefined) f.allowedOutGroupIds = json.allowed_out.join(',');
  if (json.failover !== undefined) {
    if (!Number.isInteger(json.failover) || json.failover < 0) return { error: tr("failover 应为故障转移设备组 ID，0 表示无") };
    f.failoverGroupId = json.failover;
  }
  if (json.direct_forward !== undefined) {
    if (![0, 1, 2].includes(json.direct_forward)) return { error: tr("direct_forward 只能是 0（禁止）、1（可选）、2（强制）") };
    f.directForwardMode = json.direct_forward;
  }
  if (json.udp_source_in_out !== undefined) {
    if (typeof json.udp_source_in_out !== 'boolean') return { error: tr("udp_source_in_out 应为 true 或 false") };
    f.udpSourceInOut = json.udp_source_in_out;
  }
  return { form: f };
};

const HIDE_OPTIONS = [
  { key: '0', label: tr("不隐藏") },
  { key: '1', label: tr("对非管理员用户隐藏") },
  { key: '2', label: tr("对所有用户隐藏") }
];

export default function DeviceGroupPage() {
  const [loading, setLoading] = useState(true);
  const [groups, setGroups] = useState<DeviceGroupItem[]>([]);
  const savingGroupOrder = useRef(false);
  const [nodes, setNodes] = useState<NodeItem[]>([]);
  const [orphanNodes, setOrphanNodes] = useState<NodeItem[]>([]);
  const [nodeGroups, setNodeGroups] = useState<NodeGroupOption[] | null>(null);
  const [userGroups, setUserGroups] = useState<UserGroupItem[]>([]);

  const [modalOpen, setModalOpen] = useState(false);
  const formDraftVersion = useRef(0);
  const [isEdit, setIsEdit] = useState(false);
  // 新增设备组时，类型选择之前只显示名称、用户组、类型、探针隐藏、备注；选择类型后才显示该类型对应的选项（编辑时始终已有类型）
  const [typeChosen, setTypeChosen] = useState(false);
  const jsonEditor = useAdvancedJson<DeviceGroupItem>("deviceGroup");
  const { target: jsonTarget, text: jsonText, version: jsonDraftVersion } = jsonEditor;
  const [jsonLoading, setJsonLoading] = useState(false);
  const [chainPanelOpen, setChainPanelOpen] = useState(false);
  const chainPanelId = useId();
  const [savingDraft, setSavingDraft] = useState<number | null>(null);
  const submitLoading = savingDraft !== null;
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [groupToDelete, setGroupToDelete] = useState<DeviceGroupItem | null>(null);
  const [deleteNodeModalOpen, setDeleteNodeModalOpen] = useState(false);
  const [nodeToDelete, setNodeToDelete] = useState<NodeItem | null>(null);
  const [deleteNodeLoading, setDeleteNodeLoading] = useState(false);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [form, setFormState] = useState<DeviceGroupForm>(DEFAULT_FORM);
  const setForm: typeof setFormState = (value) => {
    formDraftVersion.current++;
    setFormState(value);
  };
  const [errors, setErrors] = useState<{ [key: string]: string }>({});
  const currentNodeId = form.nodeId;
  const selectedNodeGroups = form.nodeGroupIds ?? (currentNodeId == null ? [] :
    nodeGroups?.filter(group => group.nodeIds.includes(currentNodeId)).map(group => group.id) ?? []);
  const showChainPanel = chainPanelOpen || form.chainHops.length > 0 || Boolean(errors.chainHops);
  const showInboundOptions = typeChosen && (form.direction === 'inbound' || form.direction === 'both');
  const showOutboundOptions = typeChosen && (form.direction === 'outbound' || form.direction === 'both');

  const [dockLoadingNodeId, setDockLoadingNodeId] = useState<number | null>(null);
  // 对接安装信息按节点缓存：点击对接图标时提前拉取，让后续在下拉菜单里点“复制”能在
  // 同一个点击事件栈里同步执行复制——HTTP 站点降级用的 document.execCommand('copy')
  // 要求紧跟用户操作、中间不能有 await 网络请求，否则会静默失败（仍返回 true，但实际
  // 没有复制到剪贴板），提前取好数据能避开这个坑
  const [installInfoCache, setInstallInfoCache] = useState<Record<number, InstallInfo>>({});
  const [offlineModalOpen, setOfflineModalOpen] = useState(false);
  const [offlineInfo, setOfflineInfo] = useState<InstallInfo | null>(null);
  const [offlineTitle, setOfflineTitle] = useState('');

  const [advancedModalOpen, setAdvancedModalOpen] = useState(false);
  const [advancedTarget, setAdvancedTarget] = useState<NodeItem | null>(null);
  const [advancedForm, setAdvancedForm] = useState<{ http: number; tls: number; socks: number; ss: number; proxy: string }>({ http: 0, tls: 0, socks: 0, ss: 0, proxy: '' });
  const [advancedLoading, setAdvancedLoading] = useState(false);

  const [resetModalOpen, setResetModalOpen] = useState(false);
  const [resetTargetId, setResetTargetId] = useState<number | null>(null);
  const [resetLoading, setResetLoading] = useState(false);

  const [selectedKeys, setSelectedKeys] = useState<Selection>(new Set());
  const [categories, setCategories] = useState<DeviceCategory[]>([]);
  const [categoryFilter, setCategoryFilter] = useState<number | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editingCategory, setEditingCategory] = useState<number | null>(null);
  const [categoryName, setCategoryName] = useState('');
  const [categoryBusy, setCategoryBusy] = useState(false);
  const visibleGroups = categoryFilter === null ? groups : groups.filter(g => (g.categoryId || 0) === categoryFilter);
  const visibleOrphans = categoryFilter ? [] : orphanNodes;
  const nodesById = new Map(nodes.map(node => [node.id, node]));
  const categoryNames = new Map(categories.map(c => [c.id, c.name]));
  const counts = new Map<number, number>([[0, orphanNodes.length]]);
  for (const group of groups) {
    const id = group.categoryId || 0;
    counts.set(id, (counts.get(id) || 0) + 1);
  }

  const filterByCategory = (id: number | null) => {
    setSelectedKeys(new Set());
    setCategoryFilter(id);
  };

  const resetCategoryForm = () => {
    setEditingCategory(null);
    setCategoryName('');
  };

  const changeCategory = async (remove?: DeviceCategory) => {
    if (categoryBusy) return;
    const name = categoryName.trim();
    if (!remove && (!name || name.length > 100)) {
      toast.error(tr("分组名称须为 1 到 100 个字符"));
      return;
    }
    setCategoryBusy(true);
    try {
      const res = remove ? await deleteDeviceCategory(remove.id)
        : editingCategory ? await updateDeviceCategory(editingCategory, name)
        : await createDeviceCategory(name);
      if (res.code !== 0) {
        toast.error(tr(res.msg || "分组操作失败"));
        return;
      }
      if (!remove || editingCategory === remove.id) resetCategoryForm();
      if (remove && categoryFilter === remove.id) filterByCategory(null);
      toast.success(remove ? tr("分组已删除，设备已移至未分组") : tr("分组已保存"));
      await loadData(false);
    } catch {
      toast.error(tr("分组操作失败"));
    } finally {
      setCategoryBusy(false);
    }
  };
  const [batchDeleteModalOpen, setBatchDeleteModalOpen] = useState(false);
  const [batchDeleteLoading, setBatchDeleteLoading] = useState(false);
  const [clearFlowOpen, setClearFlowOpen] = useState(false);
  const [clearFlowLoading, setClearFlowLoading] = useState(false);

  // “自动探测线路”当前的国家/地区代码；用于决定复制命令时是否加 CN 加速镜像。
  // 在页面加载时就查一次（而不是点击复制时才查），这样点“复制”时结果已经缓存好，
  // 复制动作能同步执行，避免 execCommand('copy') 因为中间插了一次 await 网络请求而失败
  const [userCountry, setUserCountry] = useState<string | null>(null);

  useEffect(() => {
    loadData();
    fetch('https://ipwho.is/').then(res => res.json()).then(data => {
      if (data?.success && data.country_code) setUserCountry(String(data.country_code).toUpperCase());
    }).catch(() => {});
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const [groupsRes, nodesRes, userGroupsRes, categoriesRes, nodeGroupsRes] = await Promise.all([
        getDeviceGroupList(true),
        getNodeList(),
        getUserGroupList(),
        listDeviceCategories(),
        getNodeGroupList()
      ]);

      if (groupsRes.code === 0) {
        setGroups(groupsRes.data || []);
        setSelectedKeys(new Set());
      } else {
        toast.error(tr(groupsRes.msg || "获取设备组失败"));
      }

      if (nodesRes.code === 0) {
        const loadedNodes = nodesRes.data || [];
        setNodes(loadedNodes);
        const groupNodeIds = new Set((groupsRes.data || []).map((group: DeviceGroupItem) => group.nodeId));
        setOrphanNodes(loadedNodes.filter((node: NodeItem) => !groupNodeIds.has(node.id)));
      }

      if (categoriesRes.code === 0) {
        const items = categoriesRes.data || [];
        setCategories(items);
        setCategoryFilter(current => current && !items.some(c => c.id === current) ? null : current);
      } else {
        toast.error(tr(categoriesRes.msg || "获取设备分组失败"));
      }

      if (nodeGroupsRes.code === 0 && Array.isArray(nodeGroupsRes.data)) {
        setNodeGroups(nodeGroupsRes.data);
      } else {
        setNodeGroups(null);
        toast.error(tr(nodeGroupsRes.msg || "获取节点组失败"));
      }

      if (userGroupsRes.code === 0) {
        setUserGroups(userGroupsRes.data || []);
      }

    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  };

  const handleAdd = () => {
    setIsEdit(false);
    setChainPanelOpen(false);
    setTypeChosen(false);
    setForm({ ...DEFAULT_FORM, categoryId: categoryFilter || 0 });
    setErrors({});
    setModalOpen(true);
  };

  // 设备组 → 编辑表单：编辑弹窗和高级编辑共用
  const groupToForm = (group: DeviceGroupItem): DeviceGroupForm => {
    const node = nodes.find(n => n.id === group.nodeId);
    return {
      id: group.id,
      name: group.name,
      nodeId: group.nodeId,
      entryIps: parseEntryIps(node?.ip),
      portRange: formatPortRange(node),
      userGroupIds: group.userGroupIds || [],
      ratio: group.ratio,
      hideInProbe: group.hideInProbe,
      direction: group.direction || 'inbound',
      protocol: group.protocol || '',
      categoryId: group.categoryId || 0,
      remark: group.remark || '',
      allowedOutGroupIds: group.allowedOutGroupIds || '',
      allowedInGroupIds: group.allowedInGroupIds || '',
      failoverGroupId: group.failoverGroupId || 0,
      udpSourceInOut: !!group.udpSourceInOut,
      directForwardMode: group.direction === 'both' ? 1 : group.directForwardMode ?? 1,
      chainHops: (group.chainHops || [])
        .slice()
        .sort((a, b) => a.hopOrder - b.hopOrder)
        .map(hop => ({ targetDeviceGroupId: hop.targetDeviceGroupId, mux: hop.mux }))
    };
  };

  const handleEdit = (group: DeviceGroupItem) => {
    setIsEdit(true);
    setChainPanelOpen(false);
    setTypeChosen(true);
    setForm(groupToForm(group));
    setErrors({});
    setModalOpen(true);
  };

  const saveAction = isEdit ? tr("编辑设备组") : tr("添加设备组");

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    if (!form.name.trim()) newErrors.name = tr("请输入设备组名称");
    if (!form.userGroupIds.length) newErrors.userGroupIds = tr("请选择用户组");
    if (form.ratio < 0) newErrors.ratio = tr("流量倍率不能小于0");
    if (!typeChosen) {
      newErrors.direction = tr("请选择类型");
    } else if (form.direction === 'chain') {
      if (form.chainHops.length === 0) {
        newErrors.chainHops = tr("链式出口至少需要配置 1 跳");
      } else if (form.chainHops.some(hop => !hop.targetDeviceGroupId)) {
        newErrors.chainHops = tr("每一跳都必须选择出口设备组");
      }
    } else if (form.direction !== 'monitor') {
      if (!parsePortRange(form.portRange)) newErrors.portRange = PORT_RANGE_ERROR;
    }
    setErrors(newErrors);
    const firstError = Object.values(newErrors)[0];
    if (firstError) showApiFailure(saveAction, { code: 400, msg: firstError });
    return !firstError;
  };

  /**
   * 链式出口只保存设备组；其它类型在同一个请求保存节点及设备组。
   * 编辑弹窗和高级编辑共用，返回接口结果，提示由调用方显示
   */
  const persistGroupForm = async (f: DeviceGroupForm, editing: boolean): Promise<{ code: number; msg?: string }> => {
    // 链式出口设备组没有自己的物理节点，不需要创建/更新 Node，直接提交设备组本身
    if (f.direction === 'chain') {
      const groupData = {
        id: f.id,
        name: f.name,
        direction: f.direction,
        userGroupIds: f.userGroupIds,
        ratio: f.ratio,
        hideInProbe: f.hideInProbe,
        categoryId: f.categoryId,
        remark: f.remark,
        chainHops: f.chainHops.map(hop => ({ targetDeviceGroupId: hop.targetDeviceGroupId, mux: hop.mux }))
      };
      return editing ? updateDeviceGroup(groupData) : createDeviceGroup(groupData);
    }

    const { portRange, directForwardMode, ...fields } = f;
    // 仅监控时隐藏端口输入框，保留设备原有设置。
    const ports = parsePortRange(f.direction === 'monitor' ? formatPortRange(nodes.find(n => n.id === f.nodeId)) : portRange);
    if (!ports) return { code: 400, msg: PORT_RANGE_ERROR };
    const node = {
      name: f.name,
      ip: joinEntryIps(f.entryIps),
      ...ports,
    };
    const groupData = { ...fields, node, directForwardMode: f.direction === 'inbound' ? directForwardMode : undefined };
    return editing ? updateDeviceGroupWithNode(groupData) : createDeviceGroupWithNode(groupData);
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    const submittedDraft = formDraftVersion.current;

    setSavingDraft(submittedDraft);
    try {
      const res = await persistGroupForm(form, isEdit);
      if (res.code === 0) {
        toast.success(res.msg && res.msg !== '操作成功' ? tr(res.msg) : isEdit ? tr("修改成功") : tr("创建成功"));
        if (submittedDraft === formDraftVersion.current) setModalOpen(false);
        loadData(false);
      } else if (submittedDraft === formDraftVersion.current) {
        showApiFailure(saveAction, res);
      }
    } catch {
      if (submittedDraft === formDraftVersion.current) showApiFailure(saveAction, { code: -1, msg: tr("保存失败，请稍后重试") });
    } finally {
      setSavingDraft(null);
    }
  };

  const handleDelete = (group: DeviceGroupItem) => {
    setGroupToDelete(group);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!groupToDelete) return;
    setDeleteLoading(true);
    try {
      const res = await deleteDeviceGroup(groupToDelete.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteModalOpen(false);
        loadData();
      } else {
        toast.error(tr(res.msg || "删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    } finally {
      setDeleteLoading(false);
    }
  };

  const handleDeleteNode = (node: NodeItem) => {
    setNodeToDelete(node);
    setDeleteNodeModalOpen(true);
  };

  const confirmDeleteNode = async () => {
    if (!nodeToDelete) return;
    setDeleteNodeLoading(true);
    try {
      const res = await deleteNode(nodeToDelete.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteNodeModalOpen(false);
        loadData();
      } else {
        toast.error(tr(res.msg || "删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    } finally {
      setDeleteNodeLoading(false);
    }
  };

  const userGroupNames = (ids?: number[]) => {
    if (!ids || ids.length === 0) return tr("所有用户可见");
    return ids.map(id => userGroups.find(g => g.id === id)?.name || `#${id}`).join(tr("、"));
  };

  const handleConfigureOrphan = (node: NodeItem) => {
    setIsEdit(false);
    setTypeChosen(false);
    setForm({ ...DEFAULT_FORM, name: node.name, nodeId: node.id, entryIps: parseEntryIps(node.ip), portRange: formatPortRange(node) });
    setErrors({});
    setModalOpen(true);
  };

  const handleViewConfig = (nodeId: number) => {
    window.open(`/nodeConfig?id=${nodeId}`, '_blank');
  };

  // 高级编辑：以 JSON 编辑设备组本身的设置，保存与编辑弹窗走同一套接口，立即生效
  const handleOpenJsonEdit = (group: DeviceGroupItem) => {
    jsonEditor.open(group, JSON.stringify(formToAdvancedJson(groupToForm(group)), null, 2));
  };

  const submitJsonEdit = async () => {
    if (!jsonTarget || jsonLoading) return;
    const submittedDraft = jsonDraftVersion.current;
    const { form: next, error } = applyAdvancedJson(groupToForm(jsonTarget), jsonText);
    if (error || !next) {
      showApiFailure(tr("编辑设备组"), { code: 400, msg: error || tr("保存失败") });
      return;
    }
    setJsonLoading(true);
    try {
      const res = await persistGroupForm(next, true);
      if (res.code !== 0) {
        if (submittedDraft === jsonDraftVersion.current) showApiFailure(tr("编辑设备组"), res);
        return;
      }
      toast.success(res.msg && res.msg !== '操作成功' ? tr(res.msg) : tr("保存成功"));
      jsonEditor.saved(submittedDraft);
      loadData(false);
    } catch (error) {
      if (submittedDraft === jsonDraftVersion.current) showApiFailure(tr("编辑设备组"), { code: -1, msg: tr("保存失败，请稍后重试") });
    } finally {
      setJsonLoading(false);
    }
  };

  const handleAdvancedEdit = (nodeId: number) => {
    const node = nodes.find(n => n.id === nodeId) || orphanNodes.find(n => n.id === nodeId) || null;
    setAdvancedTarget(node);
    setAdvancedForm({ http: node?.http || 0, tls: node?.tls || 0, socks: node?.socks || 0, ss: node?.ss || 0, proxy: node?.proxy || '' });
    setAdvancedModalOpen(true);
  };

  const submitAdvancedEdit = async () => {
    if (!advancedTarget) return;
    setAdvancedLoading(true);
    try {
      const res = await updateNode({
        id: advancedTarget.id,
        name: advancedTarget.name,
        ip: advancedTarget.ip,
        portSta: advancedTarget.portSta,
        portEnd: advancedTarget.portEnd,
        portRanges: advancedTarget.portRanges,
        ...advancedForm
      });
      if (res.code === 0) {
        toast.success(res.msg && res.msg !== '操作成功' ? tr(res.msg) : tr("高级配置已保存"));
        setAdvancedModalOpen(false);
        loadData();
      } else {
        toast.error(tr(res.msg || "保存失败"));
      }
    } catch (error) {
      toast.error(tr("保存失败"));
    } finally {
      setAdvancedLoading(false);
    }
  };

  const handleResetSecret = async (nodeId: number) => {
    setResetTargetId(nodeId);
    setResetModalOpen(true);
    if (installInfoCache[nodeId]) return;
    // 当前 Token 只用于提示，取不到时弹窗里不显示这一行
    try {
      const res = await getNodeInstallCommand(nodeId);
      if (res.code === 0) setInstallInfoCache(prev => ({ ...prev, [nodeId]: res.data as InstallInfo }));
    } catch (error) {
      console.warn('获取当前 Token 失败', error);
    }
  };

  const confirmResetSecret = async () => {
    if (!resetTargetId) return;
    setResetLoading(true);
    try {
      const res = await resetNodeSecret(resetTargetId);
      if (res.code === 0) {
        toast.success(tr("Token 已重置，请重新复制安装命令并在节点上重新配置"));
        setResetModalOpen(false);
        // 安装命令里带有 Token，重置后旧命令已失效，清掉缓存避免复制出过期命令
        setInstallInfoCache(prev => {
          const next = { ...prev };
          delete next[resetTargetId];
          return next;
        });
      } else {
        toast.error(tr(res.msg || "重置失败"));
      }
    } catch (error) {
      toast.error(tr("重置失败"));
    } finally {
      setResetLoading(false);
    }
  };

  // 点击对接图标（打开下拉菜单）时提前拉取并缓存，见 installInfoCache 上的注释
  const prefetchInstallInfo = async (nodeId: number) => {
    if (installInfoCache[nodeId]) return;
    try {
      const res = await getNodeInstallCommand(nodeId);
      if (res.code === 0) {
        setInstallInfoCache(prev => ({ ...prev, [nodeId]: res.data as InstallInfo }));
      }
    } catch {
      // 静默失败即可，handleDockAction 里没有命中缓存时会自己重新拉取
    }
  };

  // “自动探测线路”：只有确认是中国大陆网络（userCountry === 'CN'）才用镜像加速，
  // 检测失败/未知时不加镜像——跟安装脚本自身的 COUNTRY 判断逻辑保持一致
  const pickAutoCommand = (info: InstallInfo) => userCountry === 'CN' ? info.commandAuto : info.commandOverseas;

  const handleDockAction = async (nodeId: number, action: string, title: string) => {
    if (action === 'view-config') { handleViewConfig(nodeId); return; }

    const cached = installInfoCache[nodeId];
    if (cached) {
      if (action === 'copy-auto') { copyDockCommand(pickAutoCommand(cached), title); return; }
      if (action === 'copy-overseas') { copyDockCommand(cached.commandOverseas, title); return; }
      if (action === 'offline') { setOfflineInfo(cached); setOfflineTitle(title); setOfflineModalOpen(true); return; }
    }

    setDockLoadingNodeId(nodeId);
    try {
      const res = await getNodeInstallCommand(nodeId);
      if (res.code !== 0) { toast.error(tr(res.msg || "获取安装信息失败")); return; }
      const info = res.data as InstallInfo;
      setInstallInfoCache(prev => ({ ...prev, [nodeId]: info }));
      if (action === 'copy-auto') await copyDockCommand(pickAutoCommand(info), title);
      else if (action === 'copy-overseas') await copyDockCommand(info.commandOverseas, title);
      else if (action === 'offline') { setOfflineInfo(info); setOfflineTitle(title); setOfflineModalOpen(true); }
    } catch (error) {
      toast.error(tr("获取安装信息失败"));
    } finally {
      setDockLoadingNodeId(null);
    }
  };

  const renderDockMenu = (nodeId: number, title: string) => (
    <HoverDropdown
      onOpen={() => prefetchInstallInfo(nodeId)}
      trigger={<Button size="sm" variant="bordered" className="dialog-btn dock-btn" isLoading={dockLoadingNodeId === nodeId}>{tr("对接")}</Button>}
    >
      <DropdownMenu aria-label={tr("对接操作")} className="p-0" itemClasses={{ base: 'gap-2.5 rounded-small px-3 py-1.5', title: 'text-sm font-normal' }} onAction={(key) => handleDockAction(nodeId, key as string, title)}>
        <DropdownSection title={title} classNames={{ base: 'mb-0', heading: 'block border-b-1 border-default-200 px-3 pb-2 pt-1 mb-1 text-sm font-normal text-default-400' }}>
          <DropdownItem key="copy-auto" startContent={<CopyOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("复制在线安装命令 (自动探测线路)")}</DropdownItem>
          <DropdownItem key="copy-overseas" startContent={<CopyOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("复制在线安装命令 (海外主线路)")}</DropdownItem>
          <DropdownItem key="offline" startContent={<InboxOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("离线部署")}</DropdownItem>
          <DropdownItem key="view-config" startContent={<InfoCircleOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("查看节点配置（调试用）")}</DropdownItem>
        </DropdownSection>
      </DropdownMenu>
    </HoverDropdown>
  );

  const handleGroupRowDrop = async (draggedId: number, targetId: number) => {
    if (savingGroupOrder.current || draggedId === targetId) return;

    const fromIndex = visibleGroups.findIndex(g => g.id === draggedId);
    const toIndex = visibleGroups.findIndex(g => g.id === targetId);
    if (fromIndex === -1 || toIndex === -1) return;

    const visible = [...visibleGroups];
    const [moved] = visible.splice(fromIndex, 1);
    visible.splice(toIndex, 0, moved);
    const visibleIds = new Set(visible.map(g => g.id));
    let next = 0;
    const reordered = groups.map(g => visibleIds.has(g.id) ? visible[next++] : g);
    savingGroupOrder.current = true;
    setGroups(reordered);

    try {
      const res = await reorderDeviceGroups(reordered.map((g, index) => ({ id: g.id, sort: index })));
      if (res.code !== 0) {
        setGroups(groups);
        toast.error(tr(res.msg || "排序保存失败"));
        await loadData(false);
      }
    } catch (error) {
      setGroups(groups);
      toast.error(tr("排序保存失败"));
      await loadData(false);
    } finally {
      savingGroupOrder.current = false;
    }
  };

  const selectedGroups = visibleGroups.filter(g => selectedKeys === 'all' || selectedKeys.has(`group-${g.id}`));
  const selectedGroupIds = selectedGroups.map(g => g.id);
  const flowGroups = selectedGroups.filter(g => g.direction !== 'chain' && g.nodeId != null && g.usedFlow != null);
  const flowDeviceCount = new Set(flowGroups.map(g => g.nodeId)).size;

  const confirmClearFlow = async () => {
    if (clearFlowLoading || !flowDeviceCount) return;
    setClearFlowLoading(true);
    try {
      const res = await clearDeviceGroupFlow(flowGroups.map(g => g.id));
      if (res.code === 0) toast.success(tr("设备流量已重置"));
      else showApiFailure(tr("重置设备流量"), res);
    } catch {
      showApiFailure(tr("重置设备流量"), null);
    } finally {
      setClearFlowOpen(false);
      setSelectedKeys(new Set());
      setClearFlowLoading(false);
      // 部分设备写入失败时也要刷新已成功清零的设备。
      void loadData();
    }
  };

  const handleBatchDelete = async () => {
    setBatchDeleteLoading(true);
    try {
      const res = await batchDeleteDeviceGroups(selectedGroupIds);
      if (res.code === 0) {
        const warning = deviceDeletionWarning(res.data, tr);
        if (warning) showErrorDialog(warning);
        else toast.success(tr("删除成功"));
        setBatchDeleteModalOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        toast.error(tr(res.msg || "删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    } finally {
      setBatchDeleteLoading(false);
    }
  };

  const resetGroup = groups.find(g => g.nodeId === resetTargetId);

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("设备组管理 (站点管理员)")}</h1>
        </CardHeader>
        <CardBody className="p-6 gap-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>{tr("添加设备组")}</Button>
            <Button size="sm" variant="bordered" startContent={<FireOutlined />} isDisabled={loading || clearFlowLoading || !flowDeviceCount} onPress={() => setClearFlowOpen(true)}>{tr("清空流量")}</Button>
            {selectedGroupIds.length > 0 && (
              <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} onPress={() => setBatchDeleteModalOpen(true)}>{tr("批量删除")}</Button>
            )}
            <Button size="sm" variant="bordered" startContent={<SyncOutlined />} isDisabled={loading} onPress={() => loadData()}>{tr("刷新")}</Button>
            <Button size="sm" variant="bordered" className="border-dashed" startContent={<SettingOutlined />} onPress={() => setDrawerOpen(true)}>{tr("管理分组")}</Button>
            {[{ id: null, name: tr("全部") }, { id: 0, name: tr("未分组") }, ...categories].map(({ id, name }) => (
              <Chip as="button" key={id ?? 'all'} size="sm" className="cursor-pointer rounded h-[22px]"
                aria-pressed={categoryFilter === id}
                variant={categoryFilter === id ? 'solid' : 'light'}
                color={categoryFilter === id ? 'primary' : 'default'}
                onClick={() => filterByCategory(id)}>
                {id === null ? name : `${name} (${counts.get(id) || 0})`}
              </Chip>
            ))}
          </div>
          <div><RowReorder items={visibleGroups} onMove={handleGroupRowDrop}>
            <CheckboxTable removeWrapper aria-label={tr("设备列表")} selectionMode="multiple" selectedKeys={selectedKeys} onSelectionChange={setSelectedKeys} disabledKeys={visibleOrphans.map(node => `node-${node.id}`)} classNames={{ base: "w-full", table: "w-full management-table-selectable", th: "management-table-heading", td: "management-table-cell" }}>
          <TableHeader><TableColumn className="w-16">{tr("排序")}</TableColumn><TableColumn>{tr("设备 ID")}</TableColumn><TableColumn>{tr("名称")}</TableColumn><TableColumn>{tr("角色")}</TableColumn><TableColumn>{tr("节点")}</TableColumn><TableColumn>{tr("连接地址")}</TableColumn><TableColumn>{tr("所属分组")}</TableColumn><TableColumn>{tr("可见用户组")}</TableColumn><TableColumn>{tr("倍率")}</TableColumn><TableColumn>{tr("已用流量")}</TableColumn><TableColumn>{tr("备注")}</TableColumn><TableColumn>{tr("操作")}</TableColumn></TableHeader>
          <TableBody emptyContent={<EmptyState loading={loading} />}>{loading ? [] : [
            ...visibleGroups.map(group => { const isChainGroup = group.direction === 'chain'; return <TableRow key={`group-${group.id}`}><TableCell><RowReorderHandle id={group.id} name={group.name} /></TableCell><TableCell>#{group.id}</TableCell><TableCell className="font-medium">{group.name}</TableCell><TableCell>{{ inbound: tr("入口"), outbound: tr("出口"), monitor: tr("仅监控"), both: tr("入口＋出口"), chain: tr("链式出口") }[group.direction || 'inbound']}</TableCell><TableCell>{isChainGroup ? <span className="text-default-500">{(group.chainHops || []).length} {tr("跳链路", group.chainHops?.length ?? 0)}</span> : group.nodeName ?? tr("未知节点")}</TableCell>
              <TableCell>{isChainGroup || group.direction === 'monitor' || group.nodeId == null ? null : renderConnectionAddresses(nodesById.get(group.nodeId))}</TableCell>
              <TableCell>{categoryNames.get(group.categoryId || 0) || tr("未分组")}</TableCell><TableCell>{userGroupNames(group.userGroupIds)}</TableCell><TableCell>{group.ratio}</TableCell><TableCell><span className="whitespace-nowrap">{group.usedFlow == null ? "—" : formatFlow(group.usedFlow)}</span></TableCell><TableCell>{group.remark}</TableCell><TableCell><div className="flex items-center gap-2">{!isChainGroup && group.nodeId && renderDockMenu(group.nodeId, `${group.name} (#${group.id})`)}{!isChainGroup && group.nodeId && <TipButton isIconOnly size="sm" variant="flat" color="default" onPress={() => handleResetSecret(group.nodeId!)} title={tr("重置 Token")}><KeyIcon /></TipButton>}<TipButton isIconOnly size="sm" variant="flat" onPress={() => handleEdit(group)} title={tr("编辑")}><EditIcon /></TipButton><TipButton isIconOnly size="sm" variant="flat" onPress={() => handleOpenJsonEdit(group)} title={tr("高级编辑")} aria-label={tr("高级编辑")}><EditFilled /></TipButton>{!isChainGroup && group.nodeId && <TipButton isIconOnly size="sm" variant="flat" onPress={() => handleAdvancedEdit(group.nodeId!)} title={tr("设备设置")} aria-label={tr("设备设置")}><DeviceSettingIcon /></TipButton>}<TipButton isIconOnly size="sm" variant="flat" onPress={() => handleDelete(group)} title={tr("删除")}><DeleteIcon /></TipButton></div></TableCell></TableRow>; }),
            ...visibleOrphans.map(node => <TableRow key={`node-${node.id}`}><TableCell>—</TableCell><TableCell>—</TableCell><TableCell className="font-medium">{node.name}</TableCell><TableCell><span className="text-warning">{tr("未配置")}</span></TableCell><TableCell>{null}</TableCell>
              <TableCell>{renderConnectionAddresses(node)}</TableCell>
              <TableCell>{tr("未分组")}</TableCell><TableCell>—</TableCell><TableCell>—</TableCell><TableCell>—</TableCell><TableCell>{tr("此设备尚未建立设备组")}</TableCell><TableCell><div className="flex items-center gap-2">{renderDockMenu(node.id, `${node.name} (#${node.id})`)}<TipButton isIconOnly size="sm" variant="flat" color="default" onPress={() => handleResetSecret(node.id)} title={tr("重置 Token")}><KeyIcon /></TipButton><TipButton isIconOnly size="sm" variant="flat" onPress={() => handleAdvancedEdit(node.id)} title={tr("设备设置")} aria-label={tr("设备设置")}><DeviceSettingIcon /></TipButton><TipButton isIconOnly size="sm" variant="flat" onPress={() => handleDeleteNode(node)} title={tr("删除")}><DeleteIcon /></TipButton><Button size="sm" color="default" onPress={() => handleConfigureOrphan(node)}>{tr("补全配置")}</Button></div></TableCell></TableRow>)
          ]}</TableBody>
        </CheckboxTable>
          </RowReorder></div></CardBody>
      </Card>
      <button type="button" className="group-shortcut hidden lg:flex" aria-label={tr("管理分组")} onClick={() => setDrawerOpen(true)}>
        <FolderAddOutlined />{tr("分组")}
      </button>

      <GroupManageDrawer
        isOpen={drawerOpen}
        onOpenChange={open => { setDrawerOpen(open); if (!open) resetCategoryForm(); }}
        groups={categories}
        count={category => counts.get(category.id) || 0}
        nameInput={categoryName}
        onNameInputChange={setCategoryName}
        editing={editingCategory !== null}
        onCancelEdit={resetCategoryForm}
        onSubmit={() => changeCategory()}
        submitting={categoryBusy}
        onEdit={category => { setEditingCategory(category.id); setCategoryName(category.name); }}
        onDelete={category => changeCategory(category)}
      />

      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent onKeyDownCapture={saveShortcut(isEdit ? handleSubmit : undefined, submitLoading)}>
          {(onClose) => (
            <>
              <ModalHeader>{saveAction}</ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form flex flex-col gap-4" ref={element => { if (element) element.inert = !isEdit && savingDraft === formDraftVersion.current; }}>
                  <Input labelPlacement="outside-top"
                    size="sm" autoComplete="off"
                    label={tr("名称")}
                    value={form.name}
                    onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                    isInvalid={!!errors.name}
                    errorMessage={errors.name}
                    variant="bordered"
                  />

                  {form.direction !== 'chain' && (
                    <Select labelPlacement="outside-top" size="sm" variant="bordered"
                      label={tr("节点组")} selectionMode="multiple"
                      listboxProps={{ escapeKeyBehavior: "none", emptyContent: <EmptyState compact /> }}
                      placeholder={nodeGroups ? tr("请选择节点组") : tr("无法加载节点组")}
                      isDisabled={!nodeGroups}
                      selectedKeys={selectedNodeGroups.map(String)}
                      onSelectionChange={keys => {
                        const nodeGroupIds = keys === "all" ? (nodeGroups ?? []).map(group => group.id) : Array.from(keys, Number);
                        setForm(prev => ({ ...prev, nodeGroupIds }));
                      }}>
                      {(nodeGroups ?? []).map(group => (
                        <SelectItem key={String(group.id)}>{group.name || `#${group.id}`}</SelectItem>
                      ))}
                    </Select>
                  )}

                  <div>
                    <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                      size="sm"
                      selectionMode="multiple"
                      label={<HelpTooltip content={tr("仅所选用户组的用户可在添加转发规则时看到此设备组；一个设备组可以同时对多个用户组可见")}>{tr("用户组")}</HelpTooltip>}
                      placeholder={tr("请选择用户组")}
                      isInvalid={!!errors.userGroupIds}
                      errorMessage={errors.userGroupIds}
                      selectedKeys={new Set(form.userGroupIds.map(String))}
                      onSelectionChange={(keys) => {
                        const ids = Array.from(keys as Set<string>).map(Number);
                        setForm(prev => ({ ...prev, userGroupIds: ids }));
                        if (errors.userGroupIds && ids.length) setErrors(prev => ({ ...prev, userGroupIds: '' }));
                      }}
                      variant="bordered"
                    >
                      {userGroups.map(group => (
                        <SelectItem key={group.id.toString()}>{group.name || `#${group.id}`}</SelectItem>
                      ))}
                    </Select>

                    <Collapse isOpen={typeChosen && form.direction !== 'monitor'} contentClassName="pt-3">
                      <StepNumberInput labelPlacement="outside-top"
                        size="sm" autoComplete="off"
                        label={tr("倍率")}
                        unit={tr("倍")}
                        min={0}
                        step={0.01}
                        value={form.ratio.toString()}
                        onValueChange={value => setForm(prev => ({ ...prev, ratio: parseFloat(value) || 0 }))}
                        isInvalid={!!errors.ratio}
                        errorMessage={errors.ratio}
                        variant="bordered"
                      />
                    </Collapse>
                  </div>

                  <div>
                    <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                      size="sm"
                      label={<HelpTooltip content={tr("监控设备仅用于观测；入口＋出口可同时用于两种转发角色；链式出口不绑定自己的物理设备，而是把多个已有的出口设备组串成一条多跳链路")}>{tr("类型")}</HelpTooltip>}
                      isInvalid={!!errors.direction}
                      errorMessage={errors.direction}
                      selectedKeys={typeChosen ? [form.direction] : []}
                      onSelectionChange={(keys) => {
                        const selectedKey = Array.from(keys)[0] as DeviceGroupForm['direction'];
                        if (!selectedKey) return;
                        setTypeChosen(true);
                        setForm(prev => ({ ...prev, direction: selectedKey }));
                      }}
                      variant="bordered"
                    >
                      <SelectItem key="monitor">{tr("仅监控")}</SelectItem>
                      <SelectItem key="inbound">{tr("入口")}</SelectItem>
                      <SelectItem key="outbound">{tr("出口")}</SelectItem>
                      <SelectItem key="both">{tr("入口＋出口")}</SelectItem>
                      <SelectItem key="chain">{tr("链式出口")}</SelectItem>
                    </Select>

                    <Collapse isOpen={showInboundOptions} contentClassName="pt-3">
                      <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                        size="sm"
                        selectionMode="multiple"
                        label={<HelpTooltip content={tr("选填，允许使用的「出口」设备组。设置后，用户选择本入口时，未允许使用的出口将不会出现在出口选项中；留空表示不限制")}>{tr("限制出口")}</HelpTooltip>}
                        placeholder={tr("留空则不限制")}
                        selectedKeys={new Set(idListToKeys(form.allowedOutGroupIds, groups, g => (g.direction === 'outbound' || g.direction === 'both' || g.direction === 'chain') && g.id !== form.id))}
                        onSelectionChange={(keys) => setForm(prev => ({ ...prev, allowedOutGroupIds: Array.from(keys as Set<string>).join(',') }))}
                        variant="bordered"
                      >
                        {groups.filter(g => (g.direction === 'outbound' || g.direction === 'both' || g.direction === 'chain') && g.id !== form.id).map(g => (
                          <SelectItem key={g.id.toString()} textValue={`${g.name} (#${g.id})`}>{`${g.name} (#${g.id})`}</SelectItem>
                        ))}
                      </Select>
                    </Collapse>

                    <Collapse isOpen={showOutboundOptions} contentClassName="pt-3">
                      <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                        size="sm"
                        selectionMode="multiple"
                        label={<HelpTooltip content={tr("选填，允许使用的「入口」设备组。设置后，用户选择某个入口时，若本出口不允许使用，则不会出现在出口选项中；留空表示不限制")}>{tr("限制入口")}</HelpTooltip>}
                        placeholder={tr("留空则不限制")}
                        selectedKeys={new Set(idListToKeys(form.allowedInGroupIds, groups, g => (g.direction === 'inbound' || g.direction === 'both') && g.id !== form.id))}
                        onSelectionChange={(keys) => setForm(prev => ({ ...prev, allowedInGroupIds: Array.from(keys as Set<string>).join(',') }))}
                        variant="bordered"
                      >
                        {groups.filter(g => (g.direction === 'inbound' || g.direction === 'both') && g.id !== form.id).map(g => (
                          <SelectItem key={g.id.toString()} textValue={`${g.name} (#${g.id})`}>{`${g.name} (#${g.id})`}</SelectItem>
                        ))}
                      </Select>
                    </Collapse>

                    {/* 选择类型之后才显示该类型对应的选项 */}
                    <Collapse isOpen={typeChosen && form.direction !== 'chain'} contentClassName="pt-3">
                      <Collapse isOpen={form.direction !== 'monitor'} contentClassName="space-y-3 pb-3">
                        <AddressTextarea
                          label={<HelpTooltip content={tr("用户连接使用的 IP 或域名，一行一个，数量不限")}>{tr("连接地址")}</HelpTooltip>}
                          value={form.entryIps.join('\n')}
                          onChange={(e) => setForm(prev => ({ ...prev, entryIps: e.target.value.split('\n') }))}
                        />

                        <Input
                          labelPlacement="outside-top" size="sm" autoComplete="off"
                          label={<HelpTooltip content={PORT_RANGE_HELP}>{tr("端口范围")}</HelpTooltip>}
                          placeholder="1000-65535"
                          value={form.portRange}
                          onValueChange={portRange => setForm(prev => ({ ...prev, portRange }))}
                          isInvalid={!!errors.portRange}
                          errorMessage={errors.portRange}
                          variant="bordered"
                        />
                      </Collapse>

                      <Collapse isOpen={showOutboundOptions} contentClassName="pt-3">
                        <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                          size="sm"
                          label={<HelpTooltip content={tr("隧道转发使用的传输协议，留空时使用 TLS。保存后会自动同步使用该出口的规则。")}>{tr("协议")}</HelpTooltip>}
                          selectedKeys={form.protocol ? [form.protocol] : []}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string | undefined;
                            setForm(prev => ({ ...prev, protocol: selectedKey || '' }));
                          }}
                          variant="bordered"
                        >
                          <SelectItem key="tls">TLS</SelectItem>
                          <SelectItem key="wss">WSS</SelectItem>
                          <SelectItem key="tcp">TCP</SelectItem>
                          <SelectItem key="mtls">MTLS</SelectItem>
                          <SelectItem key="mwss">MWSS</SelectItem>
                          <SelectItem key="mtcp">MTCP</SelectItem>
                        </Select>
                      </Collapse>
                    </Collapse>

                    <Collapse isOpen={showOutboundOptions} contentClassName="pt-3">
                      <Select listboxProps={{ emptyContent: <EmptyState compact /> }} labelPlacement="outside-top"
                        size="sm"
                        label={<HelpTooltip content={tr("保存后会自动同步使用该出口的转发规则，相关节点离线时会在上线后重试。")}>{tr("故障转移组")}</HelpTooltip>}
                        disallowEmptySelection
                        selectedKeys={[(form.failoverGroupId || 0).toString()]}
                        onSelectionChange={(keys) => {
                          const selectedKey = Array.from(keys)[0] as string;
                          if (selectedKey !== undefined) setForm(prev => ({ ...prev, failoverGroupId: parseInt(selectedKey) || 0 }));
                        }}
                        variant="bordered"
                      >
                        {[
                          <SelectItem key="0" textValue={tr("无 (#0)")}>{tr("无 (#0)")}</SelectItem>,
                          ...groups
                            .filter(g => (g.direction === 'outbound' || g.direction === 'both') && g.id !== form.id)
                            .map(g => <SelectItem key={g.id.toString()} textValue={`${g.name} (#${g.id})`}>{`${g.name} (#${g.id})`}</SelectItem>)
                        ]}
                      </Select>
                    </Collapse>

                    <Collapse isOpen={showInboundOptions} contentClassName="space-y-3 pt-3">
                      {form.direction === 'inbound' && (
                        <DirectForwardSelect
                          value={form.directForwardMode}
                          onChange={directForwardMode => setForm(prev => ({ ...prev, directForwardMode }))}
                        />
                      )}
                      <div className="flex items-center justify-between gap-3 py-0.5">
                        <span className="min-w-0 text-sm font-semibold text-foreground">
                          <HelpTooltip content={tr("通过监听每个网卡的 IP 地址实现 UDP 源进源出，优先级高于 BIND_INBOUND。双 IP 的机器且对 UDP 有需求的，建议打开。")}>{tr("UDP 智能绑定 (源进源出)")}</HelpTooltip>
                        </span>
                        <Switch
                          size="sm"
                          aria-label={tr("UDP 智能绑定 (源进源出)")}
                          classNames={{
                            base: 'm-0 shrink-0 p-0',
                            wrapper: 'settings-switch-track m-0',
                            thumb: 'settings-switch-thumb',
                          }}
                          isSelected={form.udpSourceInOut}
                          onValueChange={(v) => setForm(prev => ({ ...prev, udpSourceInOut: v }))}
                        />
                      </div>
                    </Collapse>

                    <Collapse isOpen={form.direction !== 'chain'} contentClassName="pt-3">
                      <div className="flex items-center gap-3">
                        <span className="whitespace-nowrap text-sm font-semibold text-foreground">{tr("在探针中隐藏")}</span>
                        <Select listboxProps={{ emptyContent: <EmptyState compact /> }}
                          size="sm"
                          aria-label={tr("在探针中隐藏")}
                          className="flex-1"
                          selectedKeys={[form.hideInProbe.toString()]}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string;
                            setForm(prev => ({ ...prev, hideInProbe: parseInt(selectedKey) }));
                          }}
                          variant="bordered"
                        >
                          {HIDE_OPTIONS.map(opt => (
                            <SelectItem key={opt.key}>{opt.label}</SelectItem>
                          ))}
                        </Select>
                      </div>
                    </Collapse>
                  </div>

                  <Select labelPlacement="outside-top" label={tr("所属分组")} size="sm" variant="bordered"
                    selectedKeys={[String(form.categoryId)]}
                    onSelectionChange={keys => {
                      const key = Array.from(keys)[0];
                      if (key !== undefined) setForm(prev => ({ ...prev, categoryId: Number(key) }));
                    }}>
                    {[
                      <SelectItem key="0">{tr("未分组")}</SelectItem>,
                      ...categories.map(category => <SelectItem key={String(category.id)}>{category.name}</SelectItem>)
                    ]}
                  </Select>

                  <div>
                    <Textarea labelPlacement="outside-top"
                      size="sm" autoComplete="off"
                      label={tr("备注 (仅管理员可见)")}
                      value={form.remark}
                      onChange={(e) => setForm(prev => ({ ...prev, remark: e.target.value }))}
                      variant="bordered"
                      disableAutosize
                      rows={3}
                      classNames={{ inputWrapper: 'p-0', input: 'h-[4.5rem] min-h-[calc(2rem-2px)] resize-y px-2 py-1' }}
                    />

                    <Collapse isOpen={typeChosen && form.direction === 'chain'} contentClassName="pt-3">
                      <Collapse isOpen={!showChainPanel}>
                        <Button size="sm" variant="bordered" className="border-1 border-default-300 text-sm font-normal"
                          aria-controls={chainPanelId} aria-expanded={showChainPanel} onPress={() => setChainPanelOpen(true)}>
                          {tr("打开链式出口配置")}
                        </Button>
                      </Collapse>
                      <Collapse id={chainPanelId} isOpen={showChainPanel}>
                        <div className="rounded-small border-1 border-foreground/80">
                          <div className="border-b-1 border-default-200 px-3 py-2 text-sm font-semibold text-foreground">
                            <HelpTooltip content={tr("保存后会自动同步使用该链式出口的转发规则，相关节点离线时会在上线后重试。")}>{tr("链式出口配置")}</HelpTooltip>
                          </div>
                          <div className="space-y-3 p-3">
                            <p className="text-xs text-default-500">{tr("流量依次经过每一跳，最后一跳连到目标地址。")}</p>
                            {errors.chainHops && <p role="alert" className="sr-only">{errors.chainHops}</p>}
                            {form.chainHops.length === 0 && (
                              <p className="text-sm text-default-600">{tr("当前没有配置任何出口链，请点击“添加跳数”按钮。")}</p>
                            )}
                            {form.chainHops.map((hop, index) => (
                              <div key={index} className="space-y-2 pb-3 border-b border-dashed border-default-200 last:border-b-0 last:pb-0">
                                <div className="flex items-center justify-between">
                                  <span className="text-sm font-medium text-foreground">
                                    {tr("第")} {index + 1} {tr("跳：")}
                                    {index < form.chainHops.length - 1 ? ` ${index + 1} → ${index + 2}` : tr("（最后一跳）")}
                                  </span>
                                  <div className="flex items-center gap-3">
                                    <div className="flex items-center gap-1.5">
                                      <span className="text-xs text-default-500">Mux</span>
                                      <Switch size="sm" isSelected={hop.mux} onValueChange={(v) => setForm(prev => ({ ...prev, chainHops: prev.chainHops.map((h, i) => i === index ? { ...h, mux: v } : h) }))} />
                                    </div>
                                    <TipButton isIconOnly size="sm" variant="light" onPress={() => setForm(prev => ({ ...prev, chainHops: prev.chainHops.filter((_, i) => i !== index) }))} title={tr("删除这一跳")}>
                                      <DeleteIcon />
                                    </TipButton>
                                  </div>
                                </div>
                                <Select listboxProps={{ emptyContent: <EmptyState compact /> }} size="sm" aria-label={tr("第 {0} 跳出口", index + 1)} placeholder={tr("请选择出口")} variant="bordered"
                                  selectedKeys={hop.targetDeviceGroupId ? [hop.targetDeviceGroupId.toString()] : []}
                                  onSelectionChange={(keys) => {
                                    const selectedKey = Array.from(keys)[0] as string;
                                    setForm(prev => ({ ...prev, chainHops: prev.chainHops.map((h, i) => i === index ? { ...h, targetDeviceGroupId: selectedKey ? parseInt(selectedKey) : null } : h) }));
                                  }}
                                  renderValue={(items) => items.map((item) => <div key={item.key}>{item.rendered}</div>)}
                                >
                                  {/* 每个出口后面显示它的设备是否在线（与添加规则的出口下拉一致），方便避开离线的设备 */}
                                  {groups.filter(g => g.direction === 'outbound').map(g => (
                                    <SelectItem key={g.id.toString()} textValue={g.name}>
                                      <div className="flex items-center gap-1.5">
                                        <span className="truncate">{g.name}</span>
                                        <DeviceStatusTag group={g} />
                                      </div>
                                    </SelectItem>
                                  ))}
                                </Select>
                              </div>
                            ))}
                            <Button size="sm" variant="bordered" startContent={<PlusOutlined />} className="w-full border-1 border-dashed border-default-300 text-sm font-normal"
                              isDisabled={form.chainHops.length >= MAX_CHAIN_HOPS}
                              onPress={() => setForm(prev => ({ ...prev, chainHops: [...prev.chainHops, { targetDeviceGroupId: null, mux: false }] }))}
                            >
                              {tr("添加跳数 (")}{form.chainHops.length} / {MAX_CHAIN_HOPS})
                            </Button>
                          </div>
                        </div>
                      </Collapse>
                    </Collapse>
                  </div>
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                <Button size="sm" color="primary" className="dialog-btn" aria-keyshortcuts={isEdit ? "Control+S Meta+S" : undefined} onPress={handleSubmit} isLoading={submitLoading}>{isEdit ? tr("保存") : tr("确定")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title={tr("删除设备组")}
        message={<>{tr("你确定要删除设备组")} {groupToDelete?.name} (#{groupToDelete?.id}{tr(") 吗？")}</>}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      {/* 高级编辑：保存设备组的 JSON 配置 */}
      <AdvancedJsonDialog {...jsonEditor.dialog} ariaLabel={tr("设备组 JSON 配置")} loading={jsonLoading} submit={submitJsonEdit} />

      <OfflineDeploymentDialog
        isOpen={offlineModalOpen}
        onOpenChange={setOfflineModalOpen}
        title={offlineTitle}
        info={offlineInfo}
        onCopy={copyCommand}
      />

      {/* 设备设置：与添加设备组弹窗同一样式（紧凑宽度、无右上角关闭、标签加粗、32px 细边框控件、取消 / 确定带字距） */}
      <Modal isOpen={advancedModalOpen} onOpenChange={setAdvancedModalOpen} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent onKeyDownCapture={saveShortcut(submitAdvancedEdit, advancedLoading)}>
          {(onClose) => (
            <>
              <ModalHeader>{tr("设备设置")} {advancedTarget ? `${advancedTarget.name} (#${advancedTarget.id})` : ''}</ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form flex flex-col gap-4">
                  <div>
                    <div className="text-sm font-semibold text-foreground">
                      <HelpTooltip content={tr("节点在线时可修改。保存后，该设备会按设置屏蔽对应协议。")}>{tr("屏蔽协议")}</HelpTooltip>
                    </div>
                    <div className="mt-1">
                      {([
                        { key: 'http', label: 'HTTP' },
                        { key: 'tls', label: 'TLS' },
                        { key: 'socks', label: 'SOCKS' },
                        { key: 'ss', label: 'Shadowsocks', tip: tr("Shadowsocks 没有固定特征，只能按「首包像随机数据」判断：同时会拦截 VMess 等其他全加密协议，也可能误伤传输压缩或加密数据的普通 TCP 业务；UDP 流量不检测。需要节点版本 1.2.5 及以上且在线") },
                      ] as const).map(({ key, label, ...rest }) => (
                        <div key={key} className="flex items-center justify-between py-1.5">
                          <span className="text-sm text-foreground">{'tip' in rest ? <HelpTooltip content={rest.tip}>{label}</HelpTooltip> : label}</span>
                          <Switch size="sm" aria-label={tr("屏蔽 {0}", label)} isSelected={advancedForm[key] === 1} onValueChange={(v) => setAdvancedForm(prev => ({ ...prev, [key]: v ? 1 : 0 }))} />
                        </div>
                      ))}
                    </div>
                  </div>

                  <Input labelPlacement="outside-top" size="sm" autoComplete="off" variant="bordered"
                    label={<HelpTooltip content={tr("节点连接面板使用的 SOCKS5 或 SSH 代理，留空表示直连。请在节点在线时修改。")}>{tr("代理")}</HelpTooltip>}
                    placeholder={tr("socks5://用户名:密码@主机:端口 或 ssh://用户名:密码@主机:端口")}
                    value={advancedForm.proxy}
                    onChange={(e) => setAdvancedForm(prev => ({ ...prev, proxy: e.target.value }))}
                  />
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                <Button size="sm" color="primary" className="dialog-btn" aria-keyshortcuts="Control+S Meta+S" onPress={submitAdvancedEdit} isLoading={advancedLoading}>{tr("保存")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={resetModalOpen}
        onOpenChange={setResetModalOpen}
        title={tr("重置 token")}
        message={<>
          <p>{resetGroup ? <>{tr("你确定要重置设备组")} {resetGroup.name} (#{resetGroup.id}{tr(") 的 token 吗？")}</> : <>{tr("你确定要重置设备")} {[...nodes, ...orphanNodes].find(n => n.id === resetTargetId)?.name} (#{resetTargetId}{tr(") 的 token 吗？")}</>}</p>
          <p>{tr("重置后，一定要卸载节点端，用新的命令重新对接，机器才会上线。")}</p>
          {resetTargetId !== null && installInfoCache[resetTargetId]?.secret && <p className="break-all">{tr("当前token:")} {installInfoCache[resetTargetId].secret}</p>}
        </>}
        confirmText={tr("确定")}
        onConfirm={confirmResetSecret}
        loading={resetLoading}
      />

      <ConfirmDialog
        isOpen={clearFlowOpen}
        onOpenChange={setClearFlowOpen}
        title={tr("重置设备流量")}
        message={<>
          <p>{tr("你确定要重置选中的")} <strong>{flowDeviceCount} {tr("台设备", flowDeviceCount)}</strong>{tr("的已用流量吗？")}</p>
          <p>{tr("只清空设备本周期的流量。共用同一设备的设备组会一起归零，不影响账号和转发规则的流量。")}</p>
        </>}
        confirmText={tr("清空流量")}
        confirmDisabled={!flowDeviceCount}
        onConfirm={confirmClearFlow}
        loading={clearFlowLoading}
      />

      <ConfirmDialog
        isOpen={batchDeleteModalOpen}
        onOpenChange={setBatchDeleteModalOpen}
        title={tr("删除设备")}
        message={<>{tr("你确定要删除选中的")} {selectedGroupIds.length} {tr("个设备吗？", selectedGroupIds.length)}</>}
        confirmText={tr("确定")}
        onConfirm={handleBatchDelete}
        loading={batchDeleteLoading}
      />

      <ConfirmDialog
        isOpen={deleteNodeModalOpen}
        onOpenChange={setDeleteNodeModalOpen}
        title={tr("删除设备")}
        message={<>{tr("你确定要删除设备")} {nodeToDelete?.name} (#{nodeToDelete?.id}{tr(") 吗？")}</>}
        confirmText={tr("确定")}
        onConfirm={confirmDeleteNode}
        loading={deleteNodeLoading}
      />
    </div>
  );
}
