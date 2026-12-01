import { TipButton } from "@/components/tip-button";
import { Collapse } from "@/components/collapse";
import { QuestionCircleOutlined, DeleteOutlined, EditOutlined } from "@/components/ant-icons";
import { useState, useEffect } from "react";
import { ToolbarAddIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Table, TableHeader, TableColumn, TableBody, TableRow, TableCell } from "@heroui/table";
import type { SortDescriptor } from "@heroui/table";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Select, SelectItem } from "@heroui/select";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@heroui/modal";
import { Chip } from "@heroui/chip";
import { Spinner } from "@heroui/spinner";
import { Divider } from "@heroui/divider";
import toast from 'react-hot-toast';
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { HelpTooltip } from "@/components/help-tooltip";
import { HeaderCell, HEADER_TABLE_CLASS_NAMES, TableHeaderFilter } from "@/components/table-header-filter";
import { nextSort, SortCarets } from "@/components/table-sort";
import { DiagnosisResultItem, DispatchStats, DiagnosisLeg, DiagnosisPanelFeedback } from "@/components/tcp-ping-diagnosis";


import { 
  createTunnel, 
  getTunnelList, 
  updateTunnel, 
  deleteTunnel,
  getNodeList,
  diagnoseTunnel,
  diagnoseTunnelDetail
} from "@/api";
import RefreshButton from "@/components/refresh-button";

interface Tunnel {
  id: number;
  name: string;
  type: number; // 1: 端口转发, 2: 隧道转发
  inNodeId: number;
  outNodeId?: number;
  inIp: string;
  outIp?: string;
  protocol?: string;
  tcpListenAddr: string;
  udpListenAddr: string;
  interfaceName?: string;
  flow: number; // 1: 单向, 2: 双向
  trafficRatio: number;
  usedFlow?: number;
  status: number;
  createdTime: string;
}

interface Node {
  id: number;
  name: string;
  status: number; // 1: 在线, 0: 离线
}

interface TunnelForm {
  id?: number;
  name: string;
  type: number;
  inNodeId: number | null;
  outNodeId?: number | null;
  protocol: string;
  tcpListenAddr: string;
  udpListenAddr: string;
  interfaceName?: string;
  flow: number;
  trafficRatio: number;
  status: number;
}

interface DiagnosisResult {
  tunnelName: string;
  tunnelType: string;
  timestamp: number;
  dispatchStats?: DispatchStats;
  results: DiagnosisResultItem[];
}

const EMPTY_TEXT_FILTERS = { id: '', name: '' };
const EMPTY_OPTION_FILTERS = { type: [], entry: [], exit: [], flow: [], status: [] } as Record<
  'type' | 'entry' | 'exit' | 'flow' | 'status', string[]
>;
const TYPE_OPTIONS = [
  { value: '1', label: '端口转发' },
  { value: '2', label: '隧道转发' },
];
const FLOW_OPTIONS = [
  { value: '1', label: '单向计算' },
  { value: '2', label: '双向计算' },
];
const STATUS_OPTIONS = ['正常', '未同步', '禁用', '未知'].map(label => ({ value: label, label }));
const NO_NODE = 'no-node';

const getExitNodeId = (tunnel: Tunnel) => tunnel.type === 1 ? tunnel.inNodeId : tunnel.outNodeId;

export default function TunnelPage() {
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [tunnels, setTunnels] = useState<Tunnel[]>([]);
  const [nodeList, setNodeList] = useState<Node[] | null>(null);
  const [textFilters, setTextFilters] = useState(EMPTY_TEXT_FILTERS);
  const [optionFilters, setOptionFilters] = useState(EMPTY_OPTION_FILTERS);
  const [sortDescriptor, setSortDescriptor] = useState<SortDescriptor>();
  const nodes = nodeList ?? [];
  const nodesById = new Map(nodes.map(node => [node.id, node]));
  
  // 模态框状态
  const [modalOpen, setModalOpen] = useState(false);
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [diagnosisModalOpen, setDiagnosisModalOpen] = useState(false);
  const [isEdit, setIsEdit] = useState(false);
  const [submitLoading, setSubmitLoading] = useState(false);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [diagnosisLoading, setDiagnosisLoading] = useState(false);
  const [tunnelToDelete, setTunnelToDelete] = useState<Tunnel | null>(null);
  const [currentDiagnosisTunnel, setCurrentDiagnosisTunnel] = useState<Tunnel | null>(null);
  const [diagnosisResult, setDiagnosisResult] = useState<DiagnosisResult | null>(null);
  
  // 表单状态
  const [form, setForm] = useState<TunnelForm>({
    name: '',
    type: 1,
    inNodeId: null,
    outNodeId: null,
    protocol: 'tls',
    tcpListenAddr: '[::]',
    udpListenAddr: '[::]',
    interfaceName: '',
    flow: 1,
    trafficRatio: 1.0,
    status: 1
  });
  
  // 表单验证错误
  const [errors, setErrors] = useState<{[key: string]: string}>({});

  useEffect(() => {
    loadData();
  }, []);

  // 手动刷新：不切换到整页加载状态，按钮上的图标转圈直到数据返回；至少转满一圈，避免请求太快看不到反馈
  const handleRefresh = async () => {
    if (refreshing) return;
    setRefreshing(true);
    const minSpin = new Promise(resolve => setTimeout(resolve, 700));
    try {
      await Promise.all([loadData(false), minSpin]);
    } finally {
      setRefreshing(false);
    }
  };

  // 加载所有数据
  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const [tunnelsRes, nodesRes] = await Promise.all([
        getTunnelList(),
        getNodeList()
      ]);
      
      if (tunnelsRes.code === 0) {
        setTunnels(tunnelsRes.data || []);
      } else {
        toast.error(tunnelsRes.msg || '获取隧道列表失败');
      }
      
      if (nodesRes.code === 0) {
        setNodeList(nodesRes.data || []);
      } else {
        setNodeList(null);
        console.warn('获取节点列表失败:', nodesRes.msg);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error('加载数据失败');
    } finally {
      setLoading(false);
    }
  };

  // 表单验证
  const validateForm = (): boolean => {
    const newErrors: {[key: string]: string} = {};
    
    if (!form.name.trim()) {
      newErrors.name = '请输入隧道名称';
    } else if (form.name.length < 2 || form.name.length > 50) {
      newErrors.name = '隧道名称长度应在2-50个字符之间';
    }
    
    if (!form.inNodeId) {
      newErrors.inNodeId = '请选择入口节点';
    }
    
    if (!form.tcpListenAddr.trim()) {
      newErrors.tcpListenAddr = '请输入TCP监听地址';
    }
    
    if (!form.udpListenAddr.trim()) {
      newErrors.udpListenAddr = '请输入UDP监听地址';
    }
    
    if (form.trafficRatio < 0.0 || form.trafficRatio > 100.0) {
      newErrors.trafficRatio = '流量倍率必须在0.0-100.0之间';
    }
    
    // 隧道转发时的验证
    if (form.type === 2) {
      if (!form.outNodeId) {
        newErrors.outNodeId = '请选择出口节点';
      } else if (form.inNodeId === form.outNodeId) {
        newErrors.outNodeId = '隧道转发模式下，入口和出口不能是同一个节点';
      }
      
      if (!form.protocol) {
        newErrors.protocol = '请选择协议类型';
      }
    }
    
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  // 新增隧道
  const handleAdd = () => {
    setIsEdit(false);
    setForm({
      name: '',
      type: 1,
      inNodeId: null,
      outNodeId: null,
      protocol: 'tls',
      tcpListenAddr: '[::]',
      udpListenAddr: '[::]',
      interfaceName: '',
      flow: 1,
      trafficRatio: 1.0,
      status: 1
    });
    setErrors({});
    setModalOpen(true);
  };

  // 编辑隧道 - 只能修改部分字段
  const handleEdit = (tunnel: Tunnel) => {
    setIsEdit(true);
    setForm({
      id: tunnel.id,
      name: tunnel.name,
      type: tunnel.type,
      inNodeId: tunnel.inNodeId,
      outNodeId: tunnel.outNodeId || null,
      protocol: tunnel.protocol || 'tls',
      tcpListenAddr: tunnel.tcpListenAddr || '[::]',
      udpListenAddr: tunnel.udpListenAddr || '[::]',
      interfaceName: tunnel.interfaceName || '',
      flow: tunnel.flow,
      trafficRatio: tunnel.trafficRatio,
      status: tunnel.status
    });
    setErrors({});
    setModalOpen(true);
  };

  // 删除隧道
  const handleDelete = (tunnel: Tunnel) => {
    setTunnelToDelete(tunnel);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!tunnelToDelete) return;
    
    setDeleteLoading(true);
    try {
      const response = await deleteTunnel(tunnelToDelete.id);
      if (response.code === 0) {
        toast.success('删除成功');
        setDeleteModalOpen(false);
        setTunnelToDelete(null);
        loadData();
      } else {
        toast.error(response.msg || '删除失败');
      }
    } catch (error) {
      console.error('删除失败:', error);
      toast.error('删除失败');
    } finally {
      setDeleteLoading(false);
    }
  };

  // 隧道类型改变时的处理
  const handleTypeChange = (type: number) => {
    setForm(prev => ({
      ...prev,
      type,
      outNodeId: type === 1 ? null : prev.outNodeId,
      protocol: type === 1 ? 'tls' : prev.protocol
    }));
  };

  // 提交表单
  const handleSubmit = async () => {
    if (!validateForm()) return;
    
    setSubmitLoading(true);
    try {
      const data = { ...form };
      
      const response = isEdit 
        ? await updateTunnel(data)
        : await createTunnel(data);
        
      if (response.code === 0) {
        toast.success(isEdit && typeof response.data === 'string' ? response.data : isEdit ? '更新成功' : '创建成功');
        setModalOpen(false);
        loadData();
      } else {
        toast.error(response.msg || (isEdit ? '更新失败' : '创建失败'));
      }
    } catch (error) {
      console.error('提交失败:', error);
      toast.error('网络错误，请重试');
    } finally {
      setSubmitLoading(false);
    }
  };

  // 诊断隧道：隧道被禁用时没有在跑，诊断没有意义，不允许发起
  // 点开某一段的诊断详情时，只对这一段按「诊断详情连接次数」重新测试
  const loadTunnelDiagnosisDetail = async (result: DiagnosisResultItem): Promise<DiagnosisResultItem | null> => {
    if (!currentDiagnosisTunnel || !result.targetPort) return null;
    try {
      const response = await diagnoseTunnelDetail({
        tunnelId: currentDiagnosisTunnel.id,
        leg: result.leg,
        targetIp: result.targetIp,
        targetPort: result.targetPort
      });
      if (response.code === 0) return response.data as DiagnosisResultItem;
      toast.error(response.msg || '重新测试失败，显示首次诊断结果');
    } catch (error) {
      toast.error('重新测试失败，显示首次诊断结果');
    }
    return null;
  };

  const handleDiagnose = async (tunnel: Tunnel) => {
    if (tunnel.status !== 1) {
      toast.error('隧道未处于启用状态，暂不能诊断');
      return;
    }
    setCurrentDiagnosisTunnel(tunnel);
    setDiagnosisModalOpen(true);
    setDiagnosisLoading(true);
    setDiagnosisResult(null);

    try {
      const response = await diagnoseTunnel(tunnel.id);
      if (response.code === 0) {
        setDiagnosisResult(response.data);
      } else {
        toast.error(response.msg || '诊断失败');
        setDiagnosisResult({
          tunnelName: tunnel.name,
          tunnelType: tunnel.type === 1 ? '端口转发' : '隧道转发',
          timestamp: Date.now(),
          results: [{
            success: false,
            description: '诊断失败',
            nodeName: '-',
            nodeId: '-',
            targetIp: '-',
            targetPort: 443,
            message: response.msg || '诊断过程中发生错误'
          }]
        });
      }
    } catch (error) {
      console.error('诊断失败:', error);
      toast.error('网络错误，请重试');
      setDiagnosisResult({
        tunnelName: tunnel.name,
        tunnelType: tunnel.type === 1 ? '端口转发' : '隧道转发',
        timestamp: Date.now(),
        results: [{
          success: false,
          description: '网络错误',
          nodeName: '-',
          nodeId: '-',
          targetIp: '-',
          targetPort: 443,
          message: '无法连接到服务器'
        }]
      });
    } finally {
      setDiagnosisLoading(false);
    }
  };

  // 获取显示的IP（处理多IP）
  const getDisplayIp = (ipString?: string): string => {
    if (!ipString) return '-';
    
    const ips = ipString.split(',').map(ip => ip.trim()).filter(ip => ip);
    
    if (ips.length === 0) return '-';
    if (ips.length === 1) return ips[0];
    
    return `${ips[0]} 等${ips.length}个`;
  };

  // 获取节点名称
  const getNodeName = (nodeId?: number): string => {
    if (!nodeId) return '-';
    const node = nodesById.get(nodeId);
    return node ? node.name : `节点${nodeId}`;
  };

  // 获取状态显示
  const getStatusDisplay = (tunnel: Tunnel) => {
    if (tunnel.status === 0) return { text: '禁用', className: 'text-default-500' };
    if (tunnel.status !== 1 || nodeList === null) return { text: '未知', className: 'text-warning-600' };

    const entryOffline = nodesById.get(tunnel.inNodeId)?.status !== 1;
    const exitOffline = tunnel.type === 2 &&
      (tunnel.outNodeId == null || nodesById.get(tunnel.outNodeId)?.status !== 1);
    if (entryOffline || exitOffline) return { text: '未同步', className: 'text-default-500' };
    return { text: '正常', className: 'text-success-600' };
  };

  // 获取类型显示
  const getTypeDisplay = (type: number) => {
    switch (type) {
      case 1:
        return { text: '端口转发', color: 'primary' };
      case 2:
        return { text: '隧道转发', color: 'secondary' };
      default:
        return { text: '未知', color: 'default' };
    }
  };

  // 格式化流量
  const formatFlow = (value: number): string => {
    if (value === 0) return '0 B';
    if (value < 1024) return value + ' B';
    if (value < 1024 * 1024) return (value / 1024).toFixed(2) + ' KB';
    if (value < 1024 * 1024 * 1024) return (value / (1024 * 1024)).toFixed(2) + ' MB';
    return (value / (1024 * 1024 * 1024)).toFixed(2) + ' GB';
  };

  // 获取流量计算显示
  const getFlowDisplay = (flow: number) => {
    switch (flow) {
      case 1:
        return '单向计算';
      case 2:
        return '双向计算';
      default:
        return '未知';
    }
  };

  const nodeOptions = (ids: (number | undefined)[]) => [...new Set(ids)]
    .map(id => ({ value: String(id ?? NO_NODE), label: id == null ? '无节点' : getNodeName(id) }))
    .sort((a, b) => a.label.localeCompare(b.label, 'zh'));
  const entryOptions = nodeOptions(tunnels.map(tunnel => tunnel.inNodeId));
  const exitOptions = nodeOptions(tunnels.map(getExitNodeId));
  const idKeyword = textFilters.id.trim().replace(/^#/, '');
  const nameKeyword = textFilters.name.trim().toLowerCase();
  const hasFilters = Object.values(textFilters).some(value => value.trim())
    || Object.values(optionFilters).some(values => values.length > 0);
  const matchesOption = (key: keyof typeof optionFilters, value: string | number | undefined) =>
    optionFilters[key].length === 0 || optionFilters[key].includes(String(value ?? NO_NODE));
  const displayedTunnels = tunnels.filter(tunnel =>
    String(tunnel.id).includes(idKeyword)
    && tunnel.name.toLowerCase().includes(nameKeyword)
    && matchesOption('type', tunnel.type)
    && matchesOption('entry', tunnel.inNodeId)
    && matchesOption('exit', getExitNodeId(tunnel))
    && matchesOption('flow', tunnel.flow)
    && matchesOption('status', getStatusDisplay(tunnel).text)
  );
  if (sortDescriptor) {
    const direction = sortDescriptor.direction === 'descending' ? -1 : 1;
    displayedTunnels.sort((a, b) => {
      switch (sortDescriptor.column) {
        case 'name': return a.name.localeCompare(b.name, 'zh') * direction;
        case 'usedFlow': return ((a.usedFlow ?? 0) - (b.usedFlow ?? 0)) * direction;
        default: return (a.id - b.id) * direction;
      }
    });
  }

  const sortIcon = (key: string) => (
    <SortCarets direction={sortDescriptor?.column === key ? sortDescriptor.direction : undefined} />
  );
  const textHeader = (key: keyof typeof textFilters, label: string) => (
    <HeaderCell label={label}>
      <span className="inline-flex items-center gap-1.5">
        {sortIcon(key)}
        <TableHeaderFilter
          type="text"
          label={label}
          text={textFilters[key]}
          onTextChange={value => setTextFilters(previous => ({ ...previous, [key]: value }))}
          onClear={() => setTextFilters(previous => ({ ...previous, [key]: '' }))}
        />
      </span>
    </HeaderCell>
  );
  const optionHeader = (key: keyof typeof optionFilters, label: string, options: typeof TYPE_OPTIONS) => (
    <HeaderCell label={label}>
      <TableHeaderFilter
        type="options"
        label={label}
        options={options}
        selected={optionFilters[key]}
        onSelectedChange={values => setOptionFilters(previous => ({ ...previous, [key]: values }))}
        onClear={() => setOptionFilters(previous => ({ ...previous, [key]: [] }))}
      />
    </HeaderCell>
  );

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
        {/* 页面头部：标题 + 刷新，操作按钮在下方工具列（与其他管理页一致） */}
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">隧道管理</h1>
        </CardHeader>
        <CardBody className="p-4 space-y-3">
        <div className="flex flex-wrap items-center gap-3.5">
          <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>新增隧道</Button>
          <RefreshButton refreshing={refreshing} onRefresh={handleRefresh} />
          {hasFilters && (
            <Button size="sm" variant="light" onPress={() => {
              setTextFilters(EMPTY_TEXT_FILTERS);
              setOptionFilters(EMPTY_OPTION_FILTERS);
            }}>清除全部筛选</Button>
          )}
        </div>

        {/* 隧道列表 */}
        {tunnels.length > 0 ? (
            <div>
              <div className="settings-table-scroll">
                <Table
                  removeWrapper
                  aria-label="隧道列表"
                  sortDescriptor={sortDescriptor}
                  onSortChange={next => setSortDescriptor(previous => nextSort(previous, next))}
                  classNames={{ ...HEADER_TABLE_CLASS_NAMES, base: "w-full", table: "w-full tunnel-table" }}
                >
                  <TableHeader>
                    <TableColumn key="id" allowsSorting className="w-24">{textHeader('id', 'ID')}</TableColumn>
                    <TableColumn key="name" allowsSorting>{textHeader('name', '隧道名')}</TableColumn>
                    <TableColumn key="type">{optionHeader('type', '隧道类型', TYPE_OPTIONS)}</TableColumn>
                    <TableColumn key="entry">{optionHeader('entry', '入口', entryOptions)}</TableColumn>
                    <TableColumn key="exit">{optionHeader('exit', '出口', exitOptions)}</TableColumn>
                    <TableColumn key="flow">{optionHeader('flow', '流量配置', FLOW_OPTIONS)}</TableColumn>
                    <TableColumn key="usedFlow" allowsSorting>
                      <HeaderCell label="已用流量">{sortIcon('usedFlow')}</HeaderCell>
                    </TableColumn>
                    <TableColumn key="status">{optionHeader('status', '状态', STATUS_OPTIONS)}</TableColumn>
                    <TableColumn key="actions" align="end">操作</TableColumn>
                  </TableHeader>
                  <TableBody items={displayedTunnels} emptyContent={<EmptyState text="没有符合筛选条件的隧道" />}>
                    {(tunnel) => {
                      const statusDisplay = getStatusDisplay(tunnel);
                      const typeDisplay = getTypeDisplay(tunnel.type);
                      return (
                        <TableRow key={tunnel.id}>
                          <TableCell className="whitespace-nowrap tabular-nums">#{tunnel.id}</TableCell>
                          <TableCell className="font-medium text-foreground">{tunnel.name}</TableCell>
                          <TableCell>
                            <Chip color={typeDisplay.color as any} variant="light" size="sm" className="text-xs">{typeDisplay.text}</Chip>
                          </TableCell>
                          <TableCell>
                            <div className="font-medium">{getNodeName(tunnel.inNodeId)}</div>
                            <div className="text-xs text-default-500">{getDisplayIp(tunnel.inIp)}</div>
                          </TableCell>
                          <TableCell>
                            <div className="font-medium">{getNodeName(getExitNodeId(tunnel))}</div>
                            <div className="text-xs text-default-500">{tunnel.type === 1 ? getDisplayIp(tunnel.inIp) : getDisplayIp(tunnel.outIp)}</div>
                            {tunnel.type === 1 && <div className="text-xs text-default-400">同入口</div>}
                          </TableCell>
                          <TableCell>
                            <div className="text-sm text-foreground">{getFlowDisplay(tunnel.flow)}</div>
                            <div className="text-xs text-default-500">倍率 {tunnel.trafficRatio}x</div>
                          </TableCell>
                          <TableCell>{formatFlow(tunnel.usedFlow || 0)}</TableCell>
                          <TableCell>
                            <span className={`whitespace-nowrap text-sm ${statusDisplay.className}`}>{statusDisplay.text}</span>
                          </TableCell>
                          <TableCell>
                            <div className="flex justify-end items-center gap-1">
                              <TipButton isIconOnly size="sm" variant="flat" title={tunnel.status === 1 ? '诊断' : '仅启用状态下可诊断'} isDisabled={tunnel.status !== 1} onPress={() => handleDiagnose(tunnel)}>
                                <QuestionCircleOutlined />
                              </TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" title="编辑" onPress={() => handleEdit(tunnel)}>
                                <EditOutlined />
                              </TipButton>
                              <TipButton isIconOnly size="sm" variant="flat" color="danger" title="删除" onPress={() => handleDelete(tunnel)}>
                                <DeleteOutlined />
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
        ) : (
          /* 空状态 */
          <EmptyState />
        )}
        </CardBody>
        </Card>

        {/* 新增/编辑模态框 */}
        <Modal
          isOpen={modalOpen}
          onOpenChange={setModalOpen}
          size="2xl"
          scrollBehavior="inside"
          backdrop="opaque"
          placement="center"
          hideCloseButton
        >
          <ModalContent>
            {(onClose) => (
              <>
                <ModalHeader>
                  <h2 className="text-base font-semibold">
                    {isEdit ? '编辑隧道' : '新增隧道'}
                  </h2>
                </ModalHeader>
                <ModalBody className="py-0">
                  <div className="dialog-form space-y-3">
                    <Input labelPlacement="outside-top"
                      size="sm" autoComplete="off"
                      label="隧道名称"
                      placeholder="请输入隧道名称"
                      value={form.name}
                      onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                      isInvalid={!!errors.name}
                      errorMessage={errors.name}
                      variant="bordered"
                    />
                    
                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label="隧道类型"
                      placeholder="请选择隧道类型"
                      selectedKeys={[form.type.toString()]}
                      onSelectionChange={(keys) => {
                        const selectedKey = Array.from(keys)[0] as string;
                        if (selectedKey) {
                          handleTypeChange(parseInt(selectedKey));
                        }
                      }}
                      isInvalid={!!errors.type}
                      errorMessage={errors.type}
                      variant="bordered"
                      isDisabled={isEdit}
                    >
                      <SelectItem key="1">端口转发</SelectItem>
                      <SelectItem key="2">隧道转发</SelectItem>
                    </Select>

                    <div className="grid grid-cols-2 gap-3">
                      <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                        size="sm"
                        label="流量计算"
                        placeholder="请选择流量计算方式"
                        selectedKeys={[form.flow.toString()]}
                        onSelectionChange={(keys) => {
                          const selectedKey = Array.from(keys)[0] as string;
                          if (selectedKey) {
                            setForm(prev => ({ ...prev, flow: parseInt(selectedKey) }));
                          }
                        }}
                        isInvalid={!!errors.flow}
                        errorMessage={errors.flow}
                        variant="bordered"
                      >
                        <SelectItem key="1">单向计算（仅上传）</SelectItem>
                        <SelectItem key="2">双向计算（上传+下载）</SelectItem>
                      </Select>

                      <Input labelPlacement="outside-top"
                        size="sm" autoComplete="off"
                        label="流量倍率"
                        placeholder="请输入流量倍率"
                        type="number"
                        value={form.trafficRatio.toString()}
                        onChange={(e) => setForm(prev => ({ 
                          ...prev, 
                          trafficRatio: parseFloat(e.target.value) || 0
                        }))}
                        isInvalid={!!errors.trafficRatio}
                        errorMessage={errors.trafficRatio}
                        variant="bordered"
                        endContent={
                          <div className="pointer-events-none flex items-center">
                            <span className="text-default-400 text-small">x</span>
                          </div>
                        }
                      />
                    </div>

                    <Divider />
                    <h3 className="text-lg font-semibold">入口配置</h3>

                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label="入口节点"
                      placeholder="请选择入口节点"
                      selectedKeys={form.inNodeId ? [form.inNodeId.toString()] : []}
                      onSelectionChange={(keys) => {
                        const selectedKey = Array.from(keys)[0] as string;
                        if (selectedKey) {
                          setForm(prev => ({ ...prev, inNodeId: parseInt(selectedKey) }));
                        }
                      }}
                      isInvalid={!!errors.inNodeId}
                      errorMessage={errors.inNodeId}
                      variant="bordered"
                      isDisabled={isEdit}
                    >
                      {nodes.map((node) => (
                        <SelectItem 
                          key={node.id}
                          textValue={`${node.name} (${node.status === 1 ? '在线' : '离线'})`}
                        >
                          <div className="flex items-center justify-between">
                            <span>{node.name}</span>
                            <Chip 
                              color={node.status === 1 ? 'success' : 'danger'} 
                              variant="light" 
                              size="sm"
                            >
                              {node.status === 1 ? '在线' : '离线'}
                            </Chip>
                          </div>
                        </SelectItem>
                      ))}
                    </Select>

                    <div>
                      <div className="grid grid-cols-2 gap-3">
                        <Input labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={<HelpTooltip content="IPv6 或双栈填写 :: 或 [::]，IPv4 填写 0.0.0.0。地址不附加端口。">TCP监听地址</HelpTooltip>}
                          placeholder="请输入TCP监听地址"
                          value={form.tcpListenAddr}
                          onChange={(e) => setForm(prev => ({ ...prev, tcpListenAddr: e.target.value }))}
                          isInvalid={!!errors.tcpListenAddr}
                          errorMessage={errors.tcpListenAddr}
                          variant="bordered"
                          startContent={
                            <div className="pointer-events-none flex items-center">
                              <span className="text-default-400 text-small">TCP</span>
                            </div>
                          }
                        />

                        <Input labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={<HelpTooltip content="IPv6 或双栈填写 :: 或 [::]，IPv4 填写 0.0.0.0。地址不附加端口。">UDP监听地址</HelpTooltip>}
                          placeholder="请输入UDP监听地址"
                          value={form.udpListenAddr}
                          onChange={(e) => setForm(prev => ({ ...prev, udpListenAddr: e.target.value }))}
                          isInvalid={!!errors.udpListenAddr}
                          errorMessage={errors.udpListenAddr}
                          variant="bordered"
                          startContent={
                            <div className="pointer-events-none flex items-center">
                              <span className="text-default-400 text-small">UDP</span>
                            </div>
                          }
                        />
                      </div>

                      <Collapse isOpen={form.type === 2} contentClassName="space-y-3 pt-3">
                        <Input labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={<HelpTooltip content="用于多IP服务器指定使用那个IP和出口服务器通讯，不懂的默认为空就行">出口网卡名或IP</HelpTooltip>}
                          placeholder="请输入出口网卡名或IP"
                          value={form.interfaceName}
                          onChange={(e) => setForm(prev => ({ ...prev, interfaceName: e.target.value }))}
                          isInvalid={!!errors.interfaceName}
                          errorMessage={errors.interfaceName}
                          variant="bordered"
                        />
                        <Divider />
                        <h3 className="text-lg font-semibold">出口配置</h3>

                        <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                          size="sm"
                          label="协议类型"
                          placeholder="请选择协议类型"
                          selectedKeys={[form.protocol]}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string;
                            if (selectedKey) {
                              setForm(prev => ({ ...prev, protocol: selectedKey }));
                            }
                          }}
                          isInvalid={!!errors.protocol}
                          errorMessage={errors.protocol}
                          variant="bordered"
                        >
                          <SelectItem key="tls">TLS</SelectItem>
                          <SelectItem key="wss">WSS</SelectItem>
                          <SelectItem key="tcp">TCP</SelectItem>
                          <SelectItem key="mtls">MTLS</SelectItem>
                          <SelectItem key="mwss">MWSS</SelectItem>
                          <SelectItem key="mtcp">MTCP</SelectItem>
                        </Select>

                        <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                          size="sm"
                          label="出口节点"
                          placeholder="请选择出口节点"
                          selectedKeys={form.outNodeId ? [form.outNodeId.toString()] : []}
                          onSelectionChange={(keys) => {
                            const selectedKey = Array.from(keys)[0] as string;
                            if (selectedKey) {
                              setForm(prev => ({ ...prev, outNodeId: parseInt(selectedKey) }));
                            }
                          }}
                          isInvalid={!!errors.outNodeId}
                          errorMessage={errors.outNodeId}
                          variant="bordered"
                          isDisabled={isEdit}
                        >
                          {nodes.map((node) => (
                            <SelectItem
                              key={node.id}
                              textValue={`${node.name} (${node.status === 1 ? '在线' : '离线'})`}
                            >
                              <div className="flex items-center justify-between">
                                <span>{node.name}</span>
                                <div className="flex items-center gap-2">
                                  <Chip
                                    color={node.status === 1 ? 'success' : 'danger'}
                                    variant="light"
                                    size="sm"
                                  >
                                    {node.status === 1 ? '在线' : '离线'}
                                  </Chip>
                                  {form.inNodeId === node.id && (
                                    <Chip color="warning" variant="light" size="sm">
                                      已选为入口
                                    </Chip>
                                  )}
                                </div>
                              </div>
                            </SelectItem>
                          ))}
                        </Select>
                      </Collapse>
                    </div>

                  </div>
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>
                    取消
                  </Button>
                  <Button size="sm"
                    color="primary" className="dialog-btn"
                    onPress={handleSubmit}
                    isLoading={submitLoading}
                  >
                    {submitLoading ? (isEdit ? '更新中...' : '创建中...') : (isEdit ? '更新' : '创建')}
                  </Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>

        {/* 删除确认模态框 */}
        <ConfirmDialog
          isOpen={deleteModalOpen}
          onOpenChange={setDeleteModalOpen}
          title="删除隧道"
          message={<>你确定要删除隧道 {tunnelToDelete?.name} (#{tunnelToDelete?.id}) 吗？</>}
          confirmText="确定"
          onConfirm={confirmDelete}
          loading={deleteLoading}
        />

        {/* 诊断结果：与转发规则的诊断结果同一样式，标题只有「诊断结果 (#id)」，底部只有关闭 */}
        <Modal
          isOpen={diagnosisModalOpen}
          onOpenChange={setDiagnosisModalOpen}
          size="3xl"
          scrollBehavior="outside"
          backdrop="opaque"
          placement="center"
          hideCloseButton
          classNames={{ base: "max-w-[800px]" }}
        >
          <ModalContent>
            {(onClose) => (
              <>
                <ModalHeader>诊断结果{currentDiagnosisTunnel ? ` (#${currentDiagnosisTunnel.id})` : ''}</ModalHeader>
                <ModalBody className="py-0">
                  {diagnosisLoading ? (
                    <div className="flex items-center justify-center py-16">
                      <div className="flex items-center gap-3">
                        <Spinner size="sm" />
                        <span className="text-default-600">正在诊断...</span>
                      </div>
                    </div>
                  ) : diagnosisResult ? (
                    <div className="space-y-5">
                      <DiagnosisLeg title="入口诊断" subtitle="Inbound" results={diagnosisResult.results.filter(r => r.leg !== 'outbound')} emptyText="无数据" loadDetail={loadTunnelDiagnosisDetail} />
                      {diagnosisResult.results.filter(r => r.leg === 'outbound').length > 0 && (
                        <DiagnosisLeg title="出口诊断" subtitle="Outbounds" results={diagnosisResult.results.filter(r => r.leg === 'outbound')} loadDetail={loadTunnelDiagnosisDetail} />
                      )}
                      <DiagnosisPanelFeedback stats={diagnosisResult.dispatchStats} />
                    </div>
                  ) : (
                    <EmptyState />
                  )}
                </ModalBody>
                <ModalFooter>
                  <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>关闭</Button>
                </ModalFooter>
              </>
            )}
          </ModalContent>
        </Modal>
      </div>
    
  );
}
