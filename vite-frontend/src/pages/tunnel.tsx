import { TipButton } from "@/components/tip-button";
import { Collapse } from "@/components/collapse";
import { RightOutlined, SwapOutlined, QuestionCircleOutlined, DeleteOutlined, EditOutlined } from "@/components/ant-icons";
import { useState, useEffect, useRef } from "react";
import { ToolbarAddIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Table, TableHeader, TableColumn, TableBody, TableRow, TableCell } from "@heroui/table";
import type { SortDescriptor } from "@heroui/table";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { Chip } from "@heroui/chip";
import { Spinner } from "@heroui/spinner";
import toast from 'react-hot-toast';
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { HelpTooltip } from "@/components/help-tooltip";
import { HeaderCell, HEADER_TABLE_CLASS_NAMES, TableHeaderFilter } from "@/components/table-header-filter";
import { nextSort, SortCarets } from "@/components/table-sort";
import { DiagnosisResultDialog } from "@/components/diagnosis-result-dialog";
import { DiagnosisResultItem, DispatchStats, DiagnosisLeg, DiagnosisPanelFeedback } from "@/components/tcp-ping-diagnosis";


import { 
  createTunnel, 
  getTunnelList, 
  updateTunnel, 
  deleteTunnel,
  getNodeList,
  diagnoseTunnel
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
  trafficRatio: string;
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
const statusStyles = {
  在线: 'text-success border-success/40 bg-success/10',
  离线: 'text-danger border-danger/40 bg-danger/10',
  禁用: 'text-default-500 border-default-300 bg-default-100',
  未知: 'text-warning border-warning/40 bg-warning/10',
};
type TunnelStatus = keyof typeof statusStyles;
const STATUS_OPTIONS = Object.keys(statusStyles).map(label => ({ value: label, label }));

const tagBaseClass = 'inline-flex items-center h-5 px-1.5 rounded border text-xs leading-none whitespace-nowrap';
function StatusTag({ status }: { status: TunnelStatus }) {
  return <span className={`${tagBaseClass} ${statusStyles[status]}`}>{status}</span>;
}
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
  const draftVersion = useRef(0);
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [diagnosisModalOpen, setDiagnosisModalOpen] = useState(false);
  const diagnosisRequestId = useRef(0);
  useEffect(() => () => { diagnosisRequestId.current++; }, []);
  const [advancedOpen, setAdvancedOpen] = useState(false);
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
    trafficRatio: '1.0',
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
      newErrors.tcpListenAddr = '请输入TCP 监听地址';
    }
    
    if (!form.udpListenAddr.trim()) {
      newErrors.udpListenAddr = '请输入UDP 监听地址';
    }
    
    const ratio = Number(form.trafficRatio);
    if (ratio < 0.1 || ratio > 100 || !Number.isInteger(ratio * 10)) {
      newErrors.trafficRatio = '流量倍率须在 0.1 到 100 之间，最多一位小数';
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
    
    if (newErrors.tcpListenAddr || newErrors.udpListenAddr || newErrors.protocol) setAdvancedOpen(true);
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  // 新增隧道
  const handleAdd = () => {
    draftVersion.current++;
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
      trafficRatio: '1.0',
      status: 1
    });
    setAdvancedOpen(false);
    setErrors({});
    setModalOpen(true);
  };

  // 编辑隧道
  const handleEdit = (tunnel: Tunnel) => {
    draftVersion.current++;
    setIsEdit(true);
    setForm({
      id: tunnel.id,
      name: tunnel.name,
      type: tunnel.type,
      inNodeId: tunnel.inNodeId,
      outNodeId: tunnel.type === 2 ? tunnel.outNodeId || null : null,
      protocol: tunnel.protocol || 'tls',
      tcpListenAddr: tunnel.tcpListenAddr || '[::]',
      udpListenAddr: tunnel.udpListenAddr || '[::]',
      interfaceName: tunnel.interfaceName || '',
      flow: tunnel.flow,
      trafficRatio: String(tunnel.trafficRatio),
      status: tunnel.status
    });
    setAdvancedOpen(false);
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
    if (submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;
    
    setSubmitLoading(true);
    try {
      const data = { ...form, trafficRatio: Number(form.trafficRatio) };
      
      const response = isEdit 
        ? await updateTunnel(data)
        : await createTunnel(data);
        
      if (response.code === 0) {
        toast.success(isEdit && typeof response.data === 'string' ? response.data : isEdit ? '更新成功' : '创建成功');
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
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
  const handleDiagnose = async (tunnel: Tunnel) => {
    if (tunnel.status !== 1) {
      toast.error('隧道未处于启用状态，暂不能诊断');
      return;
    }
    const requestId = ++diagnosisRequestId.current;
    setCurrentDiagnosisTunnel(tunnel);
    setDiagnosisModalOpen(true);
    setDiagnosisLoading(true);
    setDiagnosisResult(null);

    try {
      const response = await diagnoseTunnel(tunnel.id);
      if (requestId !== diagnosisRequestId.current) return;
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
      if (requestId !== diagnosisRequestId.current) return;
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
      if (requestId === diagnosisRequestId.current) setDiagnosisLoading(false);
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
  const getStatusDisplay = (tunnel: Tunnel): TunnelStatus => {
    if (tunnel.status === 0) return '禁用';
    if (tunnel.status !== 1 || nodeList === null) return '未知';

    const entryOffline = nodesById.get(tunnel.inNodeId)?.status !== 1;
    const exitOffline = tunnel.type === 2 &&
      (tunnel.outNodeId == null || nodesById.get(tunnel.outNodeId)?.status !== 1);
    if (entryOffline || exitOffline) return '离线';
    return '在线';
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
    && matchesOption('status', getStatusDisplay(tunnel))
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
                            <StatusTag status={statusDisplay} />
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
          classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}
          scrollBehavior="outside"
          backdrop="opaque"
          placement="center"
          hideCloseButton
        >
          <ModalContent>
            {(onClose) => (
              <>
                <ModalHeader>{isEdit ? '编辑隧道' : '新增隧道'}</ModalHeader>
                <ModalBody className="py-0">
                  <div className="dialog-form flex flex-col gap-4">
                    <div>
                      <div className="mb-1 flex items-center gap-x-8 text-sm">
                        <label htmlFor="tunnel-name" className="font-semibold">隧道名称</label>
                        <button
                          type="button"
                          className="inline-flex items-center gap-1 rounded-sm text-primary hover:underline focus-visible:outline-primary"
                          aria-label={form.type === 1 ? '切换为隧道转发' : '切换为端口转发'}
                          onClick={() => handleTypeChange(form.type === 1 ? 2 : 1)}
                        >
                          <SwapOutlined className="size-3.5" />
                          {form.type === 1 ? '端口转发' : '隧道转发'}
                        </button>
                      </div>
                      <Input id="tunnel-name"
                        size="sm" autoComplete="off"
                        value={form.name}
                        onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                        isInvalid={!!errors.name}
                        errorMessage={errors.name}
                        variant="bordered"
                      />
                    </div>

                    <div>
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
                        renderValue={items => items.map(item => <div key={item.key}>{item.rendered}</div>)}
                        variant="bordered"
                      >
                        {nodes.map((node) => (
                          <SelectItem
                            key={node.id}
                            textValue={`${node.name} (${node.status === 1 ? '在线' : '离线'})`}
                          >
                            <div className="flex min-w-0 items-center gap-1.5">
                              <span className="truncate">{node.name}</span>
                              <StatusTag status={node.status === 1 ? '在线' : '离线'} />
                            </div>
                          </SelectItem>
                        ))}
                      </Select>
                      <Collapse isOpen={form.type === 2} contentClassName="pt-4">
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
                          renderValue={items => items.map(item => <div key={item.key}>{item.rendered}</div>)}
                          variant="bordered"
                        >
                          {nodes.map((node) => (
                            <SelectItem
                              key={node.id}
                              textValue={`${node.name} (${node.status === 1 ? '在线' : '离线'})`}
                            >
                              <div className="flex min-w-0 items-center gap-1.5">
                                <span className="truncate">{node.name}</span>
                                <div className="flex shrink-0 items-center gap-2">
                                  <StatusTag status={node.status === 1 ? '在线' : '离线'} />
                                  {form.inNodeId === node.id && (
                                    <span className={`${tagBaseClass} text-warning border-warning/40 bg-warning/10`}>已选为入口</span>
                                  )}
                                </div>
                              </div>
                            </SelectItem>
                          ))}
                        </Select>
                      </Collapse>
                    </div>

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
                        min={0.1}
                        max={100}
                        step={0.1}
                        value={form.trafficRatio}
                        onValueChange={trafficRatio => setForm(prev => ({ ...prev, trafficRatio }))}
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

                    <div className="overflow-hidden rounded-lg border border-default-300">
                      <button
                        type="button"
                        aria-expanded={advancedOpen}
                        aria-controls="tunnel-advanced-options"
                        onClick={() => setAdvancedOpen(open => !open)}
                        className="flex min-h-[46px] w-full cursor-pointer items-center gap-2 bg-default-100 px-4 text-left text-sm font-medium focus-visible:outline-offset-[-3px]"
                      >
                        <RightOutlined aria-hidden="true" className="collapse-chevron size-3 shrink-0" />
                        高级选项
                      </button>
                      <Collapse id="tunnel-advanced-options" isOpen={advancedOpen}>
                        <div className="border-t border-default-300 bg-content1 p-4 dark:bg-[#141414]">
                          <div className="grid grid-cols-2 gap-3">
                            <Input labelPlacement="outside-top"
                              size="sm" autoComplete="off"
                              label={<HelpTooltip content="IPv6 或双栈填写 :: 或 [::]，IPv4 填写 0.0.0.0。地址不附加端口。">TCP 监听地址</HelpTooltip>}
                              placeholder="请输入TCP 监听地址"
                              value={form.tcpListenAddr}
                              onChange={(e) => setForm(prev => ({ ...prev, tcpListenAddr: e.target.value }))}
                              isInvalid={!!errors.tcpListenAddr}
                              errorMessage={errors.tcpListenAddr}
                              variant="bordered"
                            />

                            <Input labelPlacement="outside-top"
                              size="sm" autoComplete="off"
                              label={<HelpTooltip content="IPv6 或双栈填写 :: 或 [::]，IPv4 填写 0.0.0.0。地址不附加端口。">UDP 监听地址</HelpTooltip>}
                              placeholder="请输入UDP 监听地址"
                              value={form.udpListenAddr}
                              onChange={(e) => setForm(prev => ({ ...prev, udpListenAddr: e.target.value }))}
                              isInvalid={!!errors.udpListenAddr}
                              errorMessage={errors.udpListenAddr}
                              variant="bordered"
                            />
                          </div>
                          <Collapse isOpen={form.type === 2} contentClassName="flex flex-col gap-4 pt-4">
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
                            <Input labelPlacement="outside-top"
                              size="sm" autoComplete="off"
                              label={<HelpTooltip content="多 IP 服务器可指定连接出口节点时使用的网卡或 IP，留空使用默认路由。">出口网卡名或IP</HelpTooltip>}
                              placeholder="请输入出口网卡名或IP"
                              value={form.interfaceName}
                              onChange={(e) => setForm(prev => ({ ...prev, interfaceName: e.target.value }))}
                              isInvalid={!!errors.interfaceName}
                              errorMessage={errors.interfaceName}
                              variant="bordered"
                            />
                          </Collapse>
                        </div>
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
                    {isEdit ? '保存修改' : '确定'}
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

        <DiagnosisResultDialog
          isOpen={diagnosisModalOpen}
          onOpenChange={open => {
            if (!open) diagnosisRequestId.current++;
            setDiagnosisModalOpen(open);
          }}
          title={`诊断结果${currentDiagnosisTunnel ? ` (#${currentDiagnosisTunnel.id})` : ''}`}
        >
          {diagnosisLoading ? (
            <div className="flex items-center justify-center py-16">
              <div className="flex items-center gap-3">
                <Spinner size="sm" />
                <span className="text-default-600">正在诊断...</span>
              </div>
            </div>
          ) : diagnosisResult ? (
            <div className="space-y-5">
              <DiagnosisLeg title="入口诊断" subtitle="Inbound" results={diagnosisResult.results.filter(r => r.leg !== 'outbound')} emptyText="无数据" />
              {diagnosisResult.results.filter(r => r.leg === 'outbound').length > 0 && (
                <DiagnosisLeg title="出口诊断" subtitle="Outbounds" results={diagnosisResult.results.filter(r => r.leg === 'outbound')} />
              )}
              <DiagnosisPanelFeedback stats={diagnosisResult.dispatchStats} />
            </div>
          ) : (
            <EmptyState />
          )}
        </DiagnosisResultDialog>
      </div>
    
  );
}
