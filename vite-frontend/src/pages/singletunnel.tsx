import { saveShortcut } from "@/utils/save-shortcut";
import { tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { ServerAddresses, serverAddresses, AddressTextarea } from "@/components/server-addresses";
import { DirectForwardSelect } from "@/components/direct-forward-select";
import { Collapse } from "@/components/collapse";
import { OfflineDeploymentDialog } from "@/components/offline-deployment-dialog";
import type { OfflineDownloadUrls } from "@/components/offline-deployment-downloads";
import { formatFlow } from "@/utils/format-flow";
import { showApiFailure } from "@/components/error-dialog";
import { TipButton } from "@/components/tip-button";
import { SyncOutlined, CopyOutlined, InboxOutlined, FireOutlined, DisconnectOutlined, SettingOutlined } from "@/components/ant-icons";
import { GroupManageDrawer } from "@/components/group-manage-drawer";
import { useState, useEffect } from "react";
import type { Selection } from "@react-types/shared";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import { DropdownMenu, DropdownItem, DropdownSection } from "@heroui/dropdown";
import { HoverDropdown } from "@/components/hover-dropdown";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { arrayMove } from "@dnd-kit/sortable";
import { JwtUtil } from "@/utils/jwt";
import { Chip } from "@heroui/chip";
import toast from 'react-hot-toast';
import { copyCommand, copyDockCommand } from '@/utils/copy-command';
import { DEFAULT_PORT_END, DEFAULT_PORT_STA, parsePortRange, PORT_RANGE_ERROR } from '@/utils/port-range';

import {
  createUserDeviceGroup,
  getMyDeviceGroupList,
  updateUserDeviceGroup,
  deleteUserDeviceGroup,
  getMyDeviceGroupInstallCommand,
  resetMyDeviceGroupSecret,
  clearMyDeviceGroupFlow,
  createMySingleTunnelGroup,
  getMySingleTunnelGroupList,
  updateMySingleTunnelGroup,
  deleteMySingleTunnelGroup
} from "@/api";
import { EditIcon, DeleteIcon } from "@/components/icons";
import { HelpTooltip } from "@/components/help-tooltip";
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";

interface MyDeviceGroup {
  id: number;
  name: string;
  direction: 'inbound' | 'outbound';
  protocol?: string;
  directForwardMode?: number;
  singleTunnelGroupId?: number | null;
  nodeId: number | null;
  serverIp?: string;
  addressHint?: string;
  publicIpHint?: string;
  entryIp?: string;
  portSta?: number;
  portEnd?: number;
  usedFlow?: number;
}

interface SingleTunnelGroupOption {
  id: number;
  name: string;
  deviceCount: number;
}

interface GroupForm {
  id?: number;
  name: string;
  direction: 'inbound' | 'outbound' | '';
  serverIp: string;
  entryIps: string[];
  portSta: number;
  portEnd: number;
  protocol: string;
  directForwardMode: number;
  singleTunnelGroupId: number | null;
}

interface InstallInfo {
  commandAuto: string;
  commandOverseas: string;
  offlineCommand: string;
  downloadUrls: OfflineDownloadUrls;
}

const DEFAULT_FORM: GroupForm = {
  name: '',
  direction: '',
  serverIp: '',
  entryIps: [''],
  portSta: DEFAULT_PORT_STA,
  portEnd: DEFAULT_PORT_END,
  protocol: 'tls',
  directForwardMode: 1,
  singleTunnelGroupId: null,
};


// 入口 IP/域名 存进后端时是逗号拼接的单个字符串，这里负责跟表单里"一行一个输入框"的字符串数组互相转换
const parseEntryIps = (value?: string | null): string[] => {
  const parts = (value || '').split(',').map(s => s.trim()).filter(Boolean);
  return parts.length > 0 ? parts : [''];
};
const joinEntryIps = (values: string[]): string => values.map(v => v.trim()).filter(Boolean).join(',');

// 单端隧道的个人顺序独立于管理端的设备组排序。
function orderedDevices(devices: MyDeviceGroup[], key: string | null) {
  if (!key) return devices;
  try {
    // 兼容旧版个人排序，首次读取后迁移到新键。
    let saved = localStorage.getItem(key);
    if (saved === null) {
      const previousKey = key.replace('singletunnelorder:', 'single-tunnel-order:');
      saved = localStorage.getItem(previousKey);
      if (saved !== null) {
        try {
          localStorage.setItem(key, saved);
          localStorage.removeItem(previousKey);
        } catch { /* 存储空间不足时仍沿用旧排序。 */ }
      }
    }
    const ids: number[] = JSON.parse(saved ?? '[]');
    const ranks = new Map(ids.map((id, index) => [id, index]));
    return [...devices].sort((a, b) => (ranks.get(a.id) ?? -1) - (ranks.get(b.id) ?? -1));
  } catch {
    return devices;
  }
}

export default function SingleTunnelPage() {
  const [loading, setLoading] = useState(true);
  const userId = JwtUtil.getUserIdFromToken();
  const orderKey = userId == null ? null : `singletunnelorder:${userId}`;
  const [groups, setGroups] = useState<MyDeviceGroup[]>([]);
  const [singleTunnelGroups, setSingleTunnelGroups] = useState<SingleTunnelGroupOption[]>([]);
  const [activeGroupFilter, setActiveGroupFilter] = useState<number | null>(null); // null=全部, -1=未分组

  // 现在删除分组会清除设备上的分组ID；之前删除的还留着旧ID，这些设备也算未分组，否则筛选时哪里都找不到它
  const isUngrouped = (device: MyDeviceGroup) =>
    !device.singleTunnelGroupId || !singleTunnelGroups.some(group => group.id === device.singleTunnelGroupId);
  const ungroupedDevices = groups.filter(isUngrouped);
  const visibleDevices = activeGroupFilter === null
    ? groups
    : activeGroupFilter === -1
      ? ungroupedDevices
      : groups.filter(device => device.singleTunnelGroupId === activeGroupFilter);

  const [selectedKeys, setSelectedKeys] = useState<Selection>(new Set([]));
  const [clearFlowOpen, setClearFlowOpen] = useState(false);
  const [clearFlowLoading, setClearFlowLoading] = useState(false);
  // 只算当前筛选下能看到的设备，切换分组后不会误清看不到的设备
  const selectedDevices = visibleDevices.filter(device => selectedKeys === 'all' || selectedKeys.has(String(device.id)));

  const changeFilter = (id: number | null) => {
    setSelectedKeys(new Set());
    setActiveGroupFilter(id);
  };

  const moveDevice = (from: number, to: number) => {
    const moved = arrayMove(visibleDevices, visibleDevices.findIndex(d => d.id === from), visibleDevices.findIndex(d => d.id === to));
    // 分组内拖动时保留其他设备所在的位置。
    const visibleIds = new Set(visibleDevices.map(d => d.id));
    let index = 0;
    const next = groups.map(d => visibleIds.has(d.id) ? moved[index++] : d);
    setGroups(next);
    try {
      if (orderKey) localStorage.setItem(orderKey, JSON.stringify(next.map(d => d.id)));
    } catch {
      toast.error(tr("无法在浏览器保存设备顺序"));
    }
  };

  const confirmClearFlow = async () => {
    setClearFlowLoading(true);
    try {
      const res = await clearMyDeviceGroupFlow(selectedDevices.map(device => device.id));
      if (res.code === 0) {
        toast.success(tr("设备流量已重置"));
        setClearFlowOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        showApiFailure(tr("重置设备流量"), res);
        loadData();
      }
    } catch {
      showApiFailure(tr("重置设备流量"), null);
    } finally {
      setClearFlowLoading(false);
    }
  };

  const [modalOpen, setModalOpen] = useState(false);
  const [isEdit, setIsEdit] = useState(false);
  const [submitLoading, setSubmitLoading] = useState(false);
  const [form, setForm] = useState<GroupForm>(DEFAULT_FORM);
  // 端口范围和设备管理一样用一个「起始-结束」输入框；格式不对时保留文字，提交时再提示
  const [portRangeText, setPortRangeText] = useState('');
  const [errors, setErrors] = useState<{ [key: string]: string }>({});

  const [deleteTargets, setDeleteTargets] = useState<MyDeviceGroup[]>([]);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [resetModalOpen, setResetModalOpen] = useState(false);
  const [resetTarget, setResetTarget] = useState<MyDeviceGroup | null>(null);
  const [resetLoading, setResetLoading] = useState(false);

  const [dockLoadingId, setDockLoadingId] = useState<number | null>(null);
  // 对接安装信息按设备缓存：打开对接菜单时提前拉取，这样后续在下拉菜单里点“复制”时
  // 数据已经就绪，复制动作能在点击的同一个事件栈里同步执行——不经过 HTTP 站点降级用的
  // document.execCommand('copy') 方案对“必须紧跟用户操作、中间不能有 await 网络请求”
  // 要求很严格，一旦复制前还要等一次接口返回，会静默失败（execCommand 仍返回 true，
  // 但实际没有复制到剪贴板），点了“对接”按钮后立刻取数据能避开这个坑
  const [installInfoCache, setInstallInfoCache] = useState<Record<number, InstallInfo>>({});
  const [offlineModalOpen, setOfflineModalOpen] = useState(false);
  const [offlineInfo, setOfflineInfo] = useState<InstallInfo | null>(null);
  const [offlineTitle, setOfflineTitle] = useState('');

  const [groupManageModalOpen, setGroupManageModalOpen] = useState(false);
  const [groupNameInput, setGroupNameInput] = useState('');
  const [groupEditingId, setGroupEditingId] = useState<number | null>(null);
  const [groupSubmitLoading, setGroupSubmitLoading] = useState(false);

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

  const loadData = async () => {
    setLoading(true);
    try {
      const [res, groupRes] = await Promise.all([getMyDeviceGroupList(), getMySingleTunnelGroupList()]);
      if (res.code === 0) {
        setGroups(orderedDevices(res.data || [], orderKey));
        setSelectedKeys(new Set());
      } else {
        toast.error(tr(res.msg || "获取设备列表失败"));
      }
      if (groupRes.code === 0) {
        setSingleTunnelGroups(groupRes.data || []);
      }
    } catch (error) {
      toast.error(tr("获取设备列表失败"));
    } finally {
      setLoading(false);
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
        ? await updateMySingleTunnelGroup({ id: groupEditingId, name: groupNameInput })
        : await createMySingleTunnelGroup({ name: groupNameInput });
      if (res.code === 0) {
        toast.success(groupEditingId ? tr("修改成功") : tr("创建成功"));
        setGroupNameInput('');
        setGroupEditingId(null);
        loadData();
      } else {
        toast.error(tr(res.msg || "操作失败"));
      }
    } catch (error) {
      toast.error(tr("操作失败"));
    } finally {
      setGroupSubmitLoading(false);
    }
  };

  const handleEditGroupStart = (group: SingleTunnelGroupOption) => {
    setGroupEditingId(group.id);
    setGroupNameInput(group.name);
  };

  const handleDeleteGroup = async (group: SingleTunnelGroupOption) => {
    try {
      const res = await deleteMySingleTunnelGroup(group.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        if (activeGroupFilter === group.id) {
          setActiveGroupFilter(null);
        }
        loadData();
      } else {
        toast.error(tr(res.msg || "删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    }
  };

  const handleAdd = () => {
    setIsEdit(false);
    setForm({ ...DEFAULT_FORM, singleTunnelGroupId: activeGroupFilter && activeGroupFilter > 0 ? activeGroupFilter : null });
    // 新建时端口范围留空，提交时按默认 1000-65535 处理
    setPortRangeText('');
    setErrors({});
    setModalOpen(true);
  };

  const handleEdit = (group: MyDeviceGroup) => {
    setIsEdit(true);
    setForm({
      id: group.id,
      name: group.name,
      direction: group.direction,
      serverIp: group.serverIp || '',
      entryIps: parseEntryIps(group.entryIp),
      portSta: group.portSta || DEFAULT_PORT_STA,
      portEnd: group.portEnd || DEFAULT_PORT_END,
      protocol: group.protocol || 'tls',
      directForwardMode: group.directForwardMode ?? 1,
      singleTunnelGroupId: group.singleTunnelGroupId ?? null,
    });
    setPortRangeText(`${group.portSta || DEFAULT_PORT_STA}-${group.portEnd || DEFAULT_PORT_END}`);
    setErrors({});
    setModalOpen(true);
  };

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    if (!form.name.trim()) newErrors.name = tr("请输入设备名称");
    if (!form.direction) newErrors.direction = tr("请选择设备类型");
    if (portRangeText.trim() && !parsePortRange(portRangeText)) newErrors.portRange = PORT_RANGE_ERROR;
    setErrors(newErrors);
    const firstError = Object.values(newErrors)[0];
    if (firstError) showApiFailure(isEdit ? tr("编辑设备") : tr("添加设备"), { code: 400, msg: firstError });
    return !firstError;
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    setSubmitLoading(true);
    try {
      const { entryIps, directForwardMode, ...rest } = form;
      // 入口地址留空时默认使用服务器地址
      const submitData = {
        ...rest,
        serverIp: serverAddresses(form.serverIp),
        entryIp: joinEntryIps(entryIps),
        directForwardMode: form.direction === 'inbound' ? directForwardMode : undefined,
      };
      const res = isEdit
        ? await updateUserDeviceGroup(submitData)
        : await createUserDeviceGroup(submitData);
      if (res.code === 0) {
        toast.success(isEdit ? (res.msg && res.msg !== "操作成功" ? tr(res.msg) : tr("更新成功")) : tr("添加成功"));
        setModalOpen(false);
        loadData();
      } else {
        showApiFailure(isEdit ? tr("编辑设备") : tr("添加设备"), res);
      }
    } catch {
      showApiFailure(isEdit ? tr("编辑设备") : tr("添加设备"), null);
    } finally {
      setSubmitLoading(false);
    }
  };

  const confirmDelete = async () => {
    if (deleteLoading || !deleteTargets.length) return;
    setDeleteLoading(true);
    const errors: string[] = [];
    for (const device of deleteTargets) {
      try {
        const res = await deleteUserDeviceGroup(device.id);
        if (res.code !== 0) errors.push(tr("{0}：{1}", device.name, tr(res.msg || "删除失败")));
      } catch {
        errors.push(device.name + tr("：删除失败"));
      }
    }
    if (errors.length) {
      toast.error(tr("{0} 台设备删除失败，{1}", errors.length, errors[0]));
    } else {
      toast.success(tr("删除成功"));
    }
    setDeleteTargets([]);
    setDeleteLoading(false);
    await loadData();
  };

  const handleResetSecret = (group: MyDeviceGroup) => {
    setResetTarget(group);
    setResetModalOpen(true);
  };

  const confirmResetSecret = async () => {
    if (!resetTarget) return;
    setResetLoading(true);
    try {
      const res = await resetMyDeviceGroupSecret(resetTarget.id);
      if (res.code === 0) {
        toast.success(tr("Token 已重置"));
        setResetModalOpen(false);
        // 安装命令里带有 Token，重置后旧命令已失效，清掉缓存避免复制出过期命令
        setInstallInfoCache(prev => {
          const next = { ...prev };
          delete next[resetTarget.id];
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

  // 打开对接菜单时提前拉取并缓存，见 installInfoCache 上的注释
  const prefetchInstallInfo = async (groupId: number) => {
    if (installInfoCache[groupId]) return;
    try {
      const res = await getMyDeviceGroupInstallCommand(groupId);
      if (res.code === 0) {
        setInstallInfoCache(prev => ({ ...prev, [groupId]: res.data as InstallInfo }));
      }
    } catch {
      // 静默失败即可，handleDockAction 里没有命中缓存时会自己重新拉取
    }
  };

  // “自动探测线路”：只有确认是中国大陆网络（userCountry === 'CN'）才用镜像加速，
  // 检测失败/未知时不加镜像——跟安装脚本自身的 COUNTRY 判断逻辑保持一致
  const pickAutoCommand = (info: InstallInfo) => userCountry === 'CN' ? info.commandAuto : info.commandOverseas;

  const handleDockAction = async (group: MyDeviceGroup, action: string) => {
    const title = `${group.name} (#${group.id})`;
    const cached = installInfoCache[group.id];
    if (cached) {
      if (action === 'copy-auto') { copyDockCommand(pickAutoCommand(cached), title); return; }
      if (action === 'copy-overseas') { copyDockCommand(cached.commandOverseas, title); return; }
      if (action === 'offline') { setOfflineInfo(cached); setOfflineTitle(title); setOfflineModalOpen(true); return; }
    }

    setDockLoadingId(group.id);
    try {
      const res = await getMyDeviceGroupInstallCommand(group.id);
      if (res.code !== 0) { toast.error(tr(res.msg || "获取安装信息失败")); return; }
      const info = res.data as InstallInfo;
      setInstallInfoCache(prev => ({ ...prev, [group.id]: info }));
      if (action === 'copy-auto') await copyDockCommand(pickAutoCommand(info), title);
      else if (action === 'copy-overseas') await copyDockCommand(info.commandOverseas, title);
      else if (action === 'offline') { setOfflineInfo(info); setOfflineTitle(title); setOfflineModalOpen(true); }
    } catch (error) {
      toast.error(tr("获取安装信息失败"));
    } finally {
      setDockLoadingId(null);
    }
  };

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground"><HelpTooltip content={tr("添加自己的设备作为转发规则的入口或出口，添加完成后在此获取对接命令，在你的设备上安装即可连接到面板。")}>{tr("设备组管理 (我的单端隧道)")}</HelpTooltip></h1>
        </CardHeader>
        <CardBody className="p-6 gap-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>{tr("添加设备组")}</Button>
            {selectedDevices.length > 0 && (
              <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} onPress={() => setDeleteTargets(selectedDevices)}>{tr("批量删除")}</Button>
            )}
            <Button size="sm" variant="bordered" startContent={<FireOutlined />} isDisabled={selectedDevices.length === 0} onPress={() => setClearFlowOpen(true)}>{tr("清空流量")}</Button>
            <Button size="sm" variant="bordered" startContent={<SyncOutlined />} isDisabled={loading} onPress={() => loadData()}>{tr("刷新")}</Button>
            <Button size="sm" variant="bordered" className="border-dashed" startContent={<SettingOutlined />} onPress={() => setGroupManageModalOpen(true)}>{tr("管理分组")}</Button>
            {(groups.length > 0 || singleTunnelGroups.length > 0 || activeGroupFilter !== null) && (
              <>
                <Chip
                  size="sm"
                  variant={activeGroupFilter === null ? 'solid' : 'light'}
                  color={activeGroupFilter === null ? 'primary' : 'default'}
                  className="cursor-pointer rounded h-[22px]"
                  onClick={() => changeFilter(null)}
                >
                  {tr("全部")}
                </Chip>
                {ungroupedDevices.length > 0 && (
                  <Chip
                    size="sm"
                    variant={activeGroupFilter === -1 ? 'solid' : 'light'}
                    color={activeGroupFilter === -1 ? 'primary' : 'default'}
                    className="cursor-pointer rounded h-[22px]"
                    onClick={() => changeFilter(-1)}
                  >
                    {tr("未分组 (")}{ungroupedDevices.length})
                  </Chip>
                )}
                {singleTunnelGroups.map(group => (
                  <Chip
                    key={group.id}
                    size="sm"
                    variant={activeGroupFilter === group.id ? 'solid' : 'light'}
                    color={activeGroupFilter === group.id ? 'primary' : 'default'}
                    className="cursor-pointer rounded h-[22px]"
                    onClick={() => changeFilter(group.id)}
                  >
                    {group.name} ({group.deviceCount})
                  </Chip>
                ))}
              </>
            )}
          </div>
          <RowReorder items={visibleDevices} onMove={moveDevice}>
            <CheckboxTable
              removeWrapper
              aria-label={tr("单端隧道设备")}
              selectionMode="multiple"
              selectedKeys={selectedKeys}
              onSelectionChange={setSelectedKeys}
              classNames={{ base: "w-full", table: "w-full management-table-selectable", th: "management-table-heading", td: "management-table-cell" }}
            >
              <TableHeader>
                <TableColumn className="w-16">{tr("排序")}</TableColumn>
                <TableColumn>{tr("设备 ID")}</TableColumn>
                <TableColumn>{tr("名称")}</TableColumn>
                <TableColumn>{tr("角色")}</TableColumn>
                <TableColumn>{tr("服务器")}</TableColumn>
                <TableColumn>{tr("所属分组")}</TableColumn>
                <TableColumn>{tr("已用流量")}</TableColumn>
                <TableColumn>{tr("操作")}</TableColumn>
              </TableHeader>
              <TableBody items={loading ? [] : visibleDevices} emptyContent={<EmptyState loading={loading} />}>
                {(group: MyDeviceGroup) => (
                  <TableRow key={String(group.id)}>
                    <TableCell><RowReorderHandle id={group.id} name={group.name} /></TableCell>
                    <TableCell>#{group.id}</TableCell>
                    <TableCell className="font-medium">{group.name}</TableCell>
                    <TableCell>{group.direction === 'inbound' ? tr("入口") : tr("出口")}</TableCell>
                    <TableCell className="break-all">{group.serverIp || group.addressHint || '—'}</TableCell>
                    <TableCell>{singleTunnelGroups.find(item => item.id === group.singleTunnelGroupId)?.name || tr("未分组")}</TableCell>
                    <TableCell>{formatFlow(group.usedFlow)}</TableCell>
                    <TableCell>
                      <div className="flex items-center gap-2">
                        <HoverDropdown
                          onOpen={() => prefetchInstallInfo(group.id)}
                          trigger={<Button size="sm" variant="bordered" className="dialog-btn dock-btn" isLoading={dockLoadingId === group.id}>{tr("对接")}</Button>}
                        >
                          <DropdownMenu aria-label={tr("对接操作")} className="p-0" itemClasses={{ base: 'gap-2.5 rounded-small px-3 py-1.5', title: 'text-sm font-normal' }} onAction={(key) => handleDockAction(group, key as string)}>
                            <DropdownSection title={`${group.name} (#${group.id})`} classNames={{ base: 'mb-0', heading: 'block border-b-1 border-default-200 px-3 pb-2 pt-1 mb-1 text-sm font-normal text-default-400' }}>
                              <DropdownItem key="copy-auto" startContent={<CopyOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("复制在线安装命令 (自动探测线路)")}</DropdownItem>
                              <DropdownItem key="copy-overseas" startContent={<CopyOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("复制在线安装命令 (海外主线路)")}</DropdownItem>
                              <DropdownItem key="offline" startContent={<InboxOutlined className="w-3 h-3 flex-shrink-0 text-default-500" />}>{tr("离线部署")}</DropdownItem>
                            </DropdownSection>
                          </DropdownMenu>
                        </HoverDropdown>
                        <TipButton isIconOnly size="sm" variant="flat" color="default" onPress={() => handleResetSecret(group)} title={tr("重置 Token")}>
                          <DisconnectOutlined />
                        </TipButton>
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => handleEdit(group)} title={tr("编辑")}>
                          <EditIcon />
                        </TipButton>
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => setDeleteTargets([group])} title={tr("删除")}>
                          <DeleteIcon />
                        </TipButton>
                      </div>
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </CheckboxTable>
          </RowReorder>
        </CardBody>
      </Card>

      {/* 添加 / 编辑设备：与设备管理的添加设备组弹窗同一样式（紧凑宽度、无右上角关闭、标签加粗在上、32px 细边框控件） */}
      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent onKeyDownCapture={saveShortcut(isEdit ? handleSubmit : undefined, submitLoading)}>
          {(onClose) => (
            <>
              <ModalHeader>{isEdit ? tr("编辑设备") : tr("添加设备")}</ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form flex flex-col gap-4">
                  <Input labelPlacement="outside-top"
                    size="sm" autoComplete="off"
                    label={tr("名称")}
                    value={form.name}
                    onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                    isInvalid={!!errors.name}
                    errorMessage={errors.name}
                    variant="bordered"
                  />

                  <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                    size="sm"
                    label={tr("所属分组")}
                    placeholder={tr("不分组")}
                    selectedKeys={[form.singleTunnelGroupId ? form.singleTunnelGroupId.toString() : 'none']}
                    onSelectionChange={(keys) => {
                      const selectedKey = Array.from(keys)[0] as string;
                      setForm(prev => ({ ...prev, singleTunnelGroupId: selectedKey && selectedKey !== 'none' ? parseInt(selectedKey) : null }));
                    }}
                    variant="bordered"
                  >
                    {[
                      <SelectItem key="none">{tr("不分组")}</SelectItem>,
                      ...singleTunnelGroups.map(group => (
                        <SelectItem key={group.id.toString()}>{group.name || `#${group.id}`}</SelectItem>
                      ))
                    ]}
                  </Select>

                  <div>
                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label={<HelpTooltip content={tr("该设备在转发规则中充当入口或出口，创建后不可更改")}>{tr("类型")}</HelpTooltip>}
                      isDisabled={isEdit}
                      isInvalid={!!errors.direction}
                      errorMessage={errors.direction}
                      selectedKeys={form.direction ? [form.direction] : []}
                      onSelectionChange={(keys) => {
                        const direction = Array.from(keys)[0];
                        if (direction !== 'inbound' && direction !== 'outbound') return;
                        setForm(prev => ({ ...prev, direction }));
                        setErrors(prev => ({ ...prev, direction: '' }));
                      }}
                      variant="bordered"
                    >
                      <SelectItem key="inbound">{tr("入口")}</SelectItem>
                      <SelectItem key="outbound">{tr("出口")}</SelectItem>
                    </Select>

                    <Collapse isOpen={!!form.direction} contentClassName="space-y-3 pt-3">
                      <ServerAddresses addressHint={groups.find(group => group.id === form.id)?.addressHint} publicIpHint={groups.find(group => group.id === form.id)?.publicIpHint} value={form.serverIp} onChange={serverIp => setForm(prev => ({ ...prev, serverIp }))} error={errors.serverIp} />

                      <AddressTextarea
                        label={<HelpTooltip content={tr("用户连接使用的 IP 或域名，一行一个，数量不限；留空时默认使用服务器 IP / 域名")}>{tr("连接地址")}</HelpTooltip>}
                        value={form.entryIps.join('\n')}
                        onChange={(e) => setForm(prev => ({ ...prev, entryIps: e.target.value.split('\n') }))}
                      />

                      <div>
                        <Input
                          labelPlacement="outside-top" size="sm" autoComplete="off"
                          label={<HelpTooltip content={tr("该设备可分配给转发规则使用的监听端口范围，用 - 连接起止端口，例如 2000-65535；留空时使用默认的 1000-65535")}>{tr("端口范围")}</HelpTooltip>}
                          placeholder="1000-65535"
                          value={portRangeText}
                          onChange={(e) => {
                            const text = e.target.value;
                            setPortRangeText(text);
                            // 输入形如「起始-结束」时同步到表单；格式不对时保留文字，提交校验时再提示
                            const parsed = parsePortRange(text);
                            if (parsed) setForm(prev => ({ ...prev, portSta: parsed[0], portEnd: parsed[1] }));
                            else if (!text.trim()) setForm(prev => ({ ...prev, portSta: DEFAULT_PORT_STA, portEnd: DEFAULT_PORT_END }));
                          }}
                          isInvalid={!!errors.portRange}
                          errorMessage={errors.portRange}
                          variant="bordered"
                        />

                        <Collapse isOpen={form.direction === 'inbound'} contentClassName="pt-3">
                          <DirectForwardSelect
                            value={form.directForwardMode}
                            onChange={directForwardMode => setForm(prev => ({ ...prev, directForwardMode }))}
                          />
                        </Collapse>
                        <Collapse isOpen={form.direction === 'outbound'} contentClassName="pt-3">
                          <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                            size="sm"
                            label={<HelpTooltip content={tr("该设备作为隧道转发出口节点时使用的传输协议")}>{tr("协议")}</HelpTooltip>}
                            selectedKeys={[form.protocol]}
                            onSelectionChange={(keys) => {
                              const selectedKey = Array.from(keys)[0] as string;
                              if (selectedKey) {
                                setForm(prev => ({ ...prev, protocol: selectedKey }));
                              }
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
                      </div>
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

      <OfflineDeploymentDialog
        isOpen={offlineModalOpen}
        onOpenChange={setOfflineModalOpen}
        title={offlineTitle}
        info={offlineInfo}
        onCopy={copyCommand}
      />

      <ConfirmDialog
        isOpen={deleteTargets.length > 0}
        onOpenChange={open => { if (!open && !deleteLoading) setDeleteTargets([]); }}
        title={deleteTargets.length > 1 ? tr("批量删除设备") : tr("删除设备")}
        message={<>
          <p>{tr("确定要删除以下")} {deleteTargets.length} {tr("台设备吗？", deleteTargets.length)}</p>
          <ul>{deleteTargets.map(device => <li key={device.id}>{device.name} (#{device.id})</li>)}</ul>
        </>}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <ConfirmDialog
        isOpen={resetModalOpen}
        onOpenChange={setResetModalOpen}
        title={tr("重置 Token")}
        message={tr("确定要重置设备 {0} 的 Token 吗？重置后原有 Token 将立即失效，需要重新在设备上执行安装命令，才能恢复连接。", resetTarget?.name ?? "")}
        confirmText={tr("确定")}
        onConfirm={confirmResetSecret}
        loading={resetLoading}
      />

      <ConfirmDialog
        isOpen={clearFlowOpen}
        onOpenChange={setClearFlowOpen}
        title={tr("重置设备流量")}
        message={<>{tr("你确定要重置选中的")} <strong>{selectedDevices.length} {tr("台设备", selectedDevices.length)}</strong>{tr("的已用流量吗？")}</>}
        onConfirm={confirmClearFlow}
        loading={clearFlowLoading}
      />

      <GroupManageDrawer
        isOpen={groupManageModalOpen}
        onOpenChange={(open) => {
          setGroupManageModalOpen(open);
          if (!open) {
            setGroupNameInput('');
            setGroupEditingId(null);
          }
        }}
        groups={singleTunnelGroups}
        count={(group) => group.deviceCount}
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
