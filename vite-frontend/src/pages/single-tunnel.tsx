import { ResetFlowDialog } from "@/components/reset-flow-dialog";
import { OfflineScriptDownload } from "@/components/offline-script-download";
import { formatFlow } from "@/utils/format-flow";
import { showApiFailure } from "@/components/error-dialog";
import { TipButton } from "@/components/tip-button";
import { ApiOutlined, CopyOutlined, FireOutlined, KeyOutlined, SettingOutlined } from "@/components/ant-icons";
import { GroupManageDrawer } from "@/components/group-manage-drawer";
import { useState, useEffect } from "react";
import type { Selection } from "@react-types/shared";
import { ToolbarAddIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input, Textarea } from "@heroui/input";
import { Select, SelectItem } from "@heroui/select";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@heroui/modal";
import { Spinner } from "@heroui/spinner";
import { Table, TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import { Dropdown, DropdownTrigger, DropdownMenu, DropdownItem, DropdownSection } from "@heroui/dropdown";
import { Chip } from "@heroui/chip";
import toast from 'react-hot-toast';
import { copyText } from '@/utils/clipboard';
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
import RefreshButton from "@/components/refresh-button";

interface MyDeviceGroup {
  id: number;
  name: string;
  direction: 'inbound' | 'outbound';
  protocol?: string;
  singleTunnelGroupId?: number | null;
  nodeId: number | null;
  serverIp?: string;
  entryIp?: string;
  portSta?: number;
  portEnd?: number;
  status?: number;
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
  direction: 'inbound' | 'outbound';
  serverIp: string;
  entryIps: string[];
  portSta: number;
  portEnd: number;
  protocol: string;
  singleTunnelGroupId: number | null;
}

interface InstallInfo {
  commandAuto: string;
  commandOverseas: string;
  offlineCommand: string;
  downloadUrls: { offlineAmd64: string; offlineArm64: string; offlineScript?: string };
}

const DEFAULT_FORM: GroupForm = {
  name: '',
  direction: 'outbound',
  serverIp: '',
  entryIps: [''],
  portSta: DEFAULT_PORT_STA,
  portEnd: DEFAULT_PORT_END,
  protocol: 'tls',
  singleTunnelGroupId: null,
};


// 入口 IP/域名 存进后端时是逗号拼接的单个字符串，这里负责跟表单里"一行一个输入框"的字符串数组互相转换
const parseEntryIps = (value?: string | null): string[] => {
  const parts = (value || '').split(',').map(s => s.trim()).filter(Boolean);
  return parts.length > 0 ? parts : [''];
};
const joinEntryIps = (values: string[]): string => values.map(v => v.trim()).filter(Boolean).join(',');

const DockIcon = ({ className }: { className?: string }) => (
  <ApiOutlined className={className} />
);

const KeyIcon = ({ className }: { className?: string }) => (
  <KeyOutlined className={className} />
);

const IconCopy = () => (
  <CopyOutlined />
);

export default function SingleTunnelPage() {
  const [loading, setLoading] = useState(true);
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

  const confirmClearFlow = async () => {
    setClearFlowLoading(true);
    try {
      const res = await clearMyDeviceGroupFlow(selectedDevices.map(device => device.id));
      if (res.code === 0) {
        toast.success('设备流量已重置');
        setClearFlowOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        showApiFailure('重置设备流量', res);
        loadData();
      }
    } catch {
      showApiFailure('重置设备流量', null);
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

  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [groupToDelete, setGroupToDelete] = useState<MyDeviceGroup | null>(null);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [resetModalOpen, setResetModalOpen] = useState(false);
  const [resetTarget, setResetTarget] = useState<MyDeviceGroup | null>(null);
  const [resetLoading, setResetLoading] = useState(false);

  const [dockLoadingId, setDockLoadingId] = useState<number | null>(null);
  // 对接安装信息按设备缓存：点击对接图标时提前拉取，这样后续在下拉菜单里点“复制”时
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

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const [res, groupRes] = await Promise.all([getMyDeviceGroupList(), getMySingleTunnelGroupList()]);
      if (res.code === 0) {
        setGroups(res.data || []);
      } else {
        toast.error(res.msg || '获取设备列表失败');
      }
      if (groupRes.code === 0) {
        setSingleTunnelGroups(groupRes.data || []);
      }
    } catch (error) {
      toast.error('获取设备列表失败');
    } finally {
      setLoading(false);
    }
  };

  const handleCreateGroup = async () => {
    if (!groupNameInput.trim()) {
      toast.error('请输入分组名称');
      return;
    }
    setGroupSubmitLoading(true);
    try {
      const res = groupEditingId
        ? await updateMySingleTunnelGroup({ id: groupEditingId, name: groupNameInput })
        : await createMySingleTunnelGroup({ name: groupNameInput });
      if (res.code === 0) {
        toast.success(groupEditingId ? '修改成功' : '创建成功');
        setGroupNameInput('');
        setGroupEditingId(null);
        loadData();
      } else {
        toast.error(res.msg || '操作失败');
      }
    } catch (error) {
      toast.error('操作失败');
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
        toast.success('删除成功');
        if (activeGroupFilter === group.id) {
          setActiveGroupFilter(null);
        }
        loadData();
      } else {
        toast.error(res.msg || '删除失败');
      }
    } catch (error) {
      toast.error('删除失败');
    }
  };

  const copyToClipboard = async (text: string, successMsg: string) => {
    try {
      const success = await copyText(text);
      if (success) {
        toast.success(successMsg);
      } else {
        toast.error('复制失败，请手动复制');
      }
    } catch (error) {
      toast.error('复制失败，请手动复制');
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
      singleTunnelGroupId: group.singleTunnelGroupId ?? null,
    });
    setPortRangeText(`${group.portSta || DEFAULT_PORT_STA}-${group.portEnd || DEFAULT_PORT_END}`);
    setErrors({});
    setModalOpen(true);
  };

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    if (!form.name.trim()) newErrors.name = '请输入名称';
    if (!form.serverIp.trim()) newErrors.serverIp = '请输入服务器 IP 或域名';
    if (portRangeText.trim() && !parsePortRange(portRangeText)) newErrors.portRange = PORT_RANGE_ERROR;
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleSubmit = async () => {
    if (!validateForm()) return;
    setSubmitLoading(true);
    try {
      const { entryIps, ...rest } = form;
      // 入口地址留空时默认使用服务器地址
      const submitData = { ...rest, entryIp: joinEntryIps(entryIps) || form.serverIp.trim() };
      const res = isEdit
        ? await updateUserDeviceGroup(submitData)
        : await createUserDeviceGroup(submitData);
      if (res.code === 0) {
        toast.success(isEdit ? '更新成功' : '添加成功');
        setModalOpen(false);
        loadData();
      } else {
        toast.error(res.msg || '操作失败');
      }
    } catch (error) {
      toast.error('操作失败');
    } finally {
      setSubmitLoading(false);
    }
  };

  const handleDelete = (group: MyDeviceGroup) => {
    setGroupToDelete(group);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!groupToDelete) return;
    setDeleteLoading(true);
    try {
      const res = await deleteUserDeviceGroup(groupToDelete.id);
      if (res.code === 0) {
        toast.success('删除成功');
        setDeleteModalOpen(false);
        loadData();
      } else {
        toast.error(res.msg || '删除失败');
      }
    } catch (error) {
      toast.error('删除失败');
    } finally {
      setDeleteLoading(false);
    }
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
        toast.success('Token 已重置');
        setResetModalOpen(false);
        // 安装命令里带有 Token，重置后旧命令已失效，清掉缓存避免复制出过期命令
        setInstallInfoCache(prev => {
          const next = { ...prev };
          delete next[resetTarget.id];
          return next;
        });
      } else {
        toast.error(res.msg || '重置失败');
      }
    } catch (error) {
      toast.error('重置失败');
    } finally {
      setResetLoading(false);
    }
  };

  // 点击对接图标（打开下拉菜单）时提前拉取并缓存，见 installInfoCache 上的注释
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
    const cached = installInfoCache[group.id];
    if (cached) {
      if (action === 'copy-auto') { copyToClipboard(pickAutoCommand(cached), '已复制在线安装命令（自动探测线路）'); return; }
      if (action === 'copy-overseas') { copyToClipboard(cached.commandOverseas, '已复制在线安装命令（海外主线路）'); return; }
      if (action === 'offline') { setOfflineInfo(cached); setOfflineTitle(`${group.name} (#${group.id})`); setOfflineModalOpen(true); return; }
    }

    setDockLoadingId(group.id);
    try {
      const res = await getMyDeviceGroupInstallCommand(group.id);
      if (res.code !== 0) { toast.error(res.msg || '获取安装信息失败'); return; }
      const info = res.data as InstallInfo;
      setInstallInfoCache(prev => ({ ...prev, [group.id]: info }));
      if (action === 'copy-auto') await copyToClipboard(pickAutoCommand(info), '已复制在线安装命令（自动探测线路）');
      else if (action === 'copy-overseas') await copyToClipboard(info.commandOverseas, '已复制在线安装命令（海外主线路）');
      else if (action === 'offline') { setOfflineInfo(info); setOfflineTitle(`${group.name} (#${group.id})`); setOfflineModalOpen(true); }
    } catch (error) {
      toast.error('获取安装信息失败');
    } finally {
      setDockLoadingId(null);
    }
  };

  if (loading) {
    return (
      <div className="flex items-center justify-center h-64">
        <div className="flex items-center gap-3">
          <Spinner size="sm" />
          <span className="text-default-600">正在加载...</span>
        </div>
      </div>
    );
  }

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card max-w-[1600px] mx-auto">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground"><HelpTooltip content="添加自己的设备作为转发规则的入口或出口，添加完成后在此获取对接命令，在你的设备上安装即可连接到面板。">单端隧道</HelpTooltip></h1>
        </CardHeader>
        <CardBody className="p-4 space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            <Button size="sm" variant="bordered" className="border-dashed" startContent={<SettingOutlined />} onPress={() => setGroupManageModalOpen(true)}>管理分组</Button>
            <Chip
              size="sm"
              variant={activeGroupFilter === null ? 'solid' : 'light'}
              color={activeGroupFilter === null ? 'primary' : 'default'}
              className="cursor-pointer"
              onClick={() => setActiveGroupFilter(null)}
            >
              全部
            </Chip>
            {ungroupedDevices.length > 0 && (
              <Chip
                size="sm"
                variant={activeGroupFilter === -1 ? 'solid' : 'light'}
                color={activeGroupFilter === -1 ? 'primary' : 'default'}
                className="cursor-pointer"
                onClick={() => setActiveGroupFilter(-1)}
              >
                未分组 ({ungroupedDevices.length})
              </Chip>
            )}
            {singleTunnelGroups.map(group => (
              <Chip
                key={group.id}
                size="sm"
                variant={activeGroupFilter === group.id ? 'solid' : 'light'}
                color={activeGroupFilter === group.id ? 'primary' : 'default'}
                className="cursor-pointer"
                onClick={() => setActiveGroupFilter(group.id)}
              >
                {group.name} ({group.deviceCount})
              </Chip>
            ))}
          </div>
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>添加设备</Button>
            <Button size="sm" variant="bordered" startContent={<FireOutlined />} isDisabled={selectedDevices.length === 0} onPress={() => setClearFlowOpen(true)}>重置流量</Button>
            <RefreshButton onRefresh={() => loadData(false)} />
          </div>
          <div>
          <div className="settings-table-scroll">
            <Table
              removeWrapper
              aria-label="单端隧道设备"
              selectionMode="multiple"
              selectedKeys={selectedKeys}
              onSelectionChange={setSelectedKeys}
              classNames={{ base: "w-full", table: "w-full management-table-selectable", th: "management-table-heading", td: "management-table-cell" }}
            >
              <TableHeader>
                <TableColumn>名称</TableColumn>
                <TableColumn>角色</TableColumn>
                <TableColumn>状态</TableColumn>
                <TableColumn>已用流量</TableColumn>
                <TableColumn align="end">操作</TableColumn>
              </TableHeader>
              <TableBody items={visibleDevices} emptyContent={<EmptyState text="还没有添加自己的设备" />}>
                {(group: MyDeviceGroup) => (
                  <TableRow key={group.id}>
                    <TableCell className="font-medium">{group.name}</TableCell>
                    <TableCell>{group.direction === 'inbound' ? '入口' : '出口'}</TableCell>
                    <TableCell>
                      <Chip size="sm" variant="light" color={group.status === 1 ? 'success' : 'danger'}>
                        {group.status === 1 ? '在线' : '离线'}
                      </Chip>
                    </TableCell>
                    <TableCell>{formatFlow(group.usedFlow)}</TableCell>
                    <TableCell>
                      <div className="flex justify-end items-center gap-1">
                        <Dropdown placement="bottom-end">
                          <DropdownTrigger>
                            <Button isIconOnly size="sm" variant="flat" isLoading={dockLoadingId === group.id} title="对接" onPress={() => prefetchInstallInfo(group.id)}>
                              <DockIcon className="w-4 h-4" />
                            </Button>
                          </DropdownTrigger>
                          <DropdownMenu aria-label="对接操作" onAction={(key) => handleDockAction(group, key as string)}>
                            <DropdownSection title={`${group.name} (#${group.id})`}>
                              <DropdownItem key="copy-auto">复制在线安装命令（自动探测线路）</DropdownItem>
                              <DropdownItem key="copy-overseas">复制在线安装命令（海外主线路）</DropdownItem>
                              <DropdownItem key="offline">离线部署</DropdownItem>
                            </DropdownSection>
                          </DropdownMenu>
                        </Dropdown>
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => handleEdit(group)} title="编辑">
                          <EditIcon />
                        </TipButton>
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => handleResetSecret(group)} title="重置 Token">
                          <KeyIcon />
                        </TipButton>
                        <TipButton isIconOnly size="sm" variant="flat" color="danger" onPress={() => handleDelete(group)} title="删除">
                          <DeleteIcon />
                        </TipButton>
                      </div>
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </div>
        </div>
          </CardBody>
      </Card>

      {/* 添加 / 编辑设备：与设备管理的添加设备组弹窗同一样式（紧凑宽度、无右上角关闭、标签加粗在上、32px 细边框控件） */}
      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} size="sm" scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "max-w-[416px]" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>{isEdit ? '编辑设备' : '添加设备'}</ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form space-y-3">
                  <Input labelPlacement="outside-top"
                    size="sm" autoComplete="off"
                    label="名称"
                    value={form.name}
                    onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                    isInvalid={!!errors.name}
                    errorMessage={errors.name}
                    variant="bordered"
                  />

                  {!isEdit && (
                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label={<HelpTooltip content="该设备在转发规则中充当入口还是出口">角色</HelpTooltip>}
                      selectedKeys={[form.direction]}
                      onSelectionChange={(keys) => {
                        const selectedKey = Array.from(keys)[0] as 'inbound' | 'outbound';
                        setForm(prev => ({ ...prev, direction: selectedKey || 'outbound' }));
                      }}
                      variant="bordered"
                    >
                      <SelectItem key="inbound">入口</SelectItem>
                      <SelectItem key="outbound">出口</SelectItem>
                    </Select>
                  )}

                  <Input labelPlacement="outside-top" size="sm" autoComplete="off" label="服务器 IP / 域名" placeholder="例如：203.0.113.10 或 node.example.com" value={form.serverIp} onChange={(e) => setForm(prev => ({ ...prev, serverIp: e.target.value }))} isInvalid={!!errors.serverIp} errorMessage={errors.serverIp} variant="bordered" />

                  <Textarea labelPlacement="outside-top" size="sm" autoComplete="off" variant="bordered" disableAutosize rows={3}
                    label={<HelpTooltip content="用户连接使用的 IP 或域名，一行一个，数量不限；留空时默认使用服务器 IP / 域名">连接地址</HelpTooltip>}
                    placeholder="留空默认使用服务器 IP / 域名"
                    value={form.entryIps.join('\n')}
                    onChange={(e) => setForm(prev => ({ ...prev, entryIps: e.target.value.split('\n') }))}
                    classNames={{ input: 'resize-y min-h-[4.5rem]' }}
                  />

                  <Input
                    labelPlacement="outside-top" size="sm" autoComplete="off"
                    label={<HelpTooltip content="该设备可分配给转发规则使用的监听端口范围，用 - 连接起止端口，例如 2000-65535；留空时使用默认的 1000-65535">端口范围</HelpTooltip>}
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

                  {form.direction === 'outbound' && (
                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label={<HelpTooltip content="该设备作为隧道转发出口节点时使用的传输协议">协议</HelpTooltip>}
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
                  )}

                  <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                    size="sm"
                    label="所属分组"
                    placeholder="不分组"
                    selectedKeys={[form.singleTunnelGroupId ? form.singleTunnelGroupId.toString() : 'none']}
                    onSelectionChange={(keys) => {
                      const selectedKey = Array.from(keys)[0] as string;
                      setForm(prev => ({ ...prev, singleTunnelGroupId: selectedKey && selectedKey !== 'none' ? parseInt(selectedKey) : null }));
                    }}
                    variant="bordered"
                  >
                    {[
                      <SelectItem key="none">不分组</SelectItem>,
                      ...singleTunnelGroups.map(group => (
                        <SelectItem key={group.id.toString()}>{group.name || `#${group.id}`}</SelectItem>
                      ))
                    ]}
                  </Select>
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>取消</Button>
                <Button size="sm" color="primary" className="dialog-btn" onPress={handleSubmit} isLoading={submitLoading}>确定</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <Modal isOpen={offlineModalOpen} onOpenChange={setOfflineModalOpen} size="lg" scrollBehavior="outside" backdrop="opaque" placement="center">
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader className="flex items-center gap-2">
                <svg className="w-6 h-6 flex-shrink-0" viewBox="0 0 24 24" aria-hidden="true">
                  <circle cx="12" cy="12" r="11" fill="#6f9bff" />
                  <circle cx="12" cy="7.4" r="1.5" fill="#15161a" />
                  <rect x="10.7" y="10.2" width="2.6" height="7.6" rx="1.3" fill="#15161a" />
                </svg>
                <h2 className="text-lg font-semibold">离线部署</h2>
              </ModalHeader>
              <ModalBody>
                <div className="space-y-4 text-sm">
                  <div className="space-y-2">
                    <div className="text-default-600">请按目标机器的架构下载离线包。</div>
                    <div className="flex flex-col gap-1">
                      <a className="text-primary underline break-all" href={offlineInfo?.downloadUrls.offlineAmd64} target="_blank" rel="noopener noreferrer">flux-panel-offline-amd64.zip（x86_64）</a>
                      <a className="text-primary underline break-all" href={offlineInfo?.downloadUrls.offlineArm64} target="_blank" rel="noopener noreferrer">flux-panel-offline-arm64.zip（aarch64）</a>
                    </div>
                    <OfflineScriptDownload url={offlineInfo?.downloadUrls.offlineScript} />
                  </div>

                  <div className="space-y-2 pt-1 border-t border-default-100">
                    <div className="text-default-600 pt-3">『{offlineTitle}』的离线对接命令：</div>
                    <div className="relative bg-default-100 dark:bg-content2 rounded-lg p-3 pr-10">
                      <code className="block font-mono text-xs whitespace-pre-wrap break-all text-foreground">{offlineInfo?.offlineCommand}</code>
                      <button
                        type="button"
                        className="absolute right-2 top-2 text-default-400 hover:text-foreground"
                        title="复制命令"
                        onClick={() => offlineInfo && copyToClipboard(offlineInfo.offlineCommand, '已复制离线对接命令')}
                      >
                        <IconCopy />
                      </button>
                    </div>
                  </div>

                  <p className="text-default-500 text-xs leading-relaxed">
                    {offlineInfo?.downloadUrls.offlineScript
                      ? '将离线包上传到目标机器，保留原文件名或改名为 offline.zip，在离线包所在目录运行以上命令。如果包内缺少脚本，请将单独下载的 offline.sh 放到离线包旁边。'
                      : '将离线包上传到目标机器并重命名为 offline.zip，再在离线包所在目录运行以上命令。'}
                  </p>
                  <p className="text-default-400 text-xs">提示：离线安装依赖 unzip 命令，请自行安装。</p>
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" color="primary" onPress={onClose}>知道了</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title="删除设备"
        message={<>你确定要删除设备 {groupToDelete?.name} (#{groupToDelete?.id}) 吗？</>}
        confirmText="确定"
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <ConfirmDialog
        isOpen={resetModalOpen}
        onOpenChange={setResetModalOpen}
        title="重置 Token"
        message={<>确定要重置设备 {resetTarget?.name} 的 Token 吗？重置后原有 Token 将立即失效，需要重新在设备上执行安装命令，才能恢复连接。</>}
        confirmText="确定"
        confirmColor="danger"
        onConfirm={confirmResetSecret}
        loading={resetLoading}
      />

      <ResetFlowDialog
        isOpen={clearFlowOpen}
        onClose={() => setClearFlowOpen(false)}
        title="重置设备流量"
        usage={selectedDevices.reduce((total, device) => total + (device.usedFlow ?? 0), 0)}
        onConfirm={confirmClearFlow}
        loading={clearFlowLoading}
      >
        仅重置选中的 <strong>{selectedDevices.length} 台设备</strong> 的已用流量，账号流量额度不变。
      </ResetFlowDialog>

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
