import { InlineError } from "@/components/error-notice";
import { tr } from "../i18n/index.ts";
import { useState, useEffect, useMemo, useRef } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Textarea } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import { DiagnosisResultDialog } from "@/components/diagnosis-result-dialog";
import { isEditForbidden, showEditForbidden } from "@/components/error-dialog";
import toast from 'react-hot-toast';

import { Table, TableHeader, TableColumn, TableBody, TableRow, TableCell } from "@heroui/table";
import { HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";
import { Modal, ModalContent, ModalHeader, ModalBody } from "@/components/draggable-modal";
import { getDeviceGroupList, getNodeList, runLookingGlass } from "@/api";
import { EmptyState } from "@/components/empty-state";
import { TerminalBox, TERM_TEXT, TERM_DIM, TERM_ERR } from "@/components/terminal-box";
import { lookingGlassTime } from "@/utils/diagnosis-time";
import { formatIcmpPing } from "@/utils/icmp-ping";
import { DiagnosisGroup, DiagnosisPanelFeedback, type PingAttempt } from "@/components/tcp-ping-diagnosis";
import { formatTcpPing } from "@/utils/tcp-ping";

interface NodeOption {
  id: number;
  name: string;
  status: number; // 1: 在线, 0: 离线
}

const directionLabels = {
  inbound: tr("入口"), outbound: tr("出口"), both: tr("入口＋出口"), monitor: tr("仅监控"), chain: tr("链式出口"),
};

interface DeviceGroup {
  id: number;
  name: string;
  direction: keyof typeof directionLabels;
  nodeId: number | null;
  chainHops?: { targetDeviceGroupId: number }[];
}

function buildDeviceRows(groups: DeviceGroup[], nodes: NodeOption[]) {
  const visible = new Map(nodes.map(node => [node.id, node]));
  const groupNodes = new Map(groups.map(group => [group.id, group.nodeId]));
  const assigned = new Set(groupNodes.values());
  const rows: { key: string; group?: DeviceGroup; name: string; type: string; online: NodeOption[] }[] = groups.map(group => {
    const ids = group.direction === "chain"
      ? (group.chainHops ?? []).map(hop => groupNodes.get(hop.targetDeviceGroupId))
      : [group.nodeId];
    const online = Array.from(new Set(ids)).flatMap(id => {
      const node = id == null ? undefined : visible.get(id);
      return node?.status === 1 ? [node] : [];
    });
    return { key: `group-${group.id}`, group, name: group.name, type: directionLabels[group.direction] ?? "—", online };
  });
  // 管理员还可诊断尚未分配到设备组的节点。
  for (const node of nodes) {
    if (!assigned.has(node.id)) {
      rows.push({ key: `node-${node.id}`, name: node.name, type: tr("未分组"), online: node.status === 1 ? [node] : [] });
    }
  }
  return rows;
}

interface PingResultData {
  ip?: string;
  port?: number;
  success: boolean;
  averageTime?: number;
  packetLoss?: number;
  errorMessage?: string;
  attempts?: PingAttempt[];
}

interface RawOutputResultData {
  host: string;
  success: boolean;
  output?: string;
  errorMessage?: string;
}

interface LookingGlassResult {
  nodeId: number;
  nodeName: string;
  type: DiagnosisType;
  target: string;
  data: PingResultData & RawOutputResultData;
}

type DiagnosisType = 'ping' | 'traceroute' | 'mtr' | 'dns' | 'icmp_ping';

interface TargetRun {
  target: string;
  status: 'pending' | 'running' | 'done';
  result?: LookingGlassResult;
  timing?: ReturnType<typeof lookingGlassTime>;
  error?: string;
}

// 一次最多诊断的目标数：后端一次只诊断一个目标，这里逐个发起，限制数量避免长时间占用节点
const MAX_TARGETS = 10;

// 目标按换行、逗号、分号或空格拆分，去掉空项和重复项
const parseTargets = (text: string): string[] =>
  Array.from(new Set(text.split(/[\s,;，；]+/).map(t => t.trim()).filter(Boolean)));

const TARGET_PLACEHOLDERS: Record<DiagnosisType, string> = {
  ping: tr("example.com:443 或 1.2.3.4（不填端口默认 80）"),
  traceroute: tr("example.com 或 1.2.3.4"),
  mtr: tr("example.com 或 1.2.3.4"),
  dns: 'example.com',
  icmp_ping: tr("example.com 或 1.2.3.4"),
};

export default function LookingGlassPage() {
  const [nodeListStatus, setNodeListStatus] = useState<'loading' | 'ready' | 'error'>('loading');
  const [loadAttempt, setLoadAttempt] = useState(0);
  const [nodes, setNodes] = useState<NodeOption[]>([]);
  const [groups, setGroups] = useState<DeviceGroup[]>([]);
  const rows = useMemo(() => buildDeviceRows(groups, nodes), [groups, nodes]);
  const [selection, setSelection] = useState<{ node: NodeOption; group?: DeviceGroup } | null>(null);
  const selectedNode = selection?.node;
  const group = selection?.group;
  const [type, setType] = useState<DiagnosisType>('icmp_ping');
  const [target, setTarget] = useState('');
  const runVersion = useRef(0);
  const [running, setRunning] = useState(false);
  // 每个目标一项：按顺序逐个诊断，诊断完一个显示一个
  const [items, setItems] = useState<TargetRun[]>([]);
  const stats = {
    sent: items.filter(item => item.status !== 'pending').length,
    failed: items.filter(item => item.error).length,
    recovered: items.filter(item => item.result).length,
  };

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const [res, groupRes] = await Promise.all([getNodeList(), getDeviceGroupList()]);
        if (!active) return;
        if (res.code === 0 && groupRes.code === 0) {
          setGroups(groupRes.data || []);
          setNodes(res.data || []);
          setNodeListStatus('ready');
        } else {
          setNodeListStatus('error');
        }
      } catch {
        if (active) setNodeListStatus('error');
      }
    })();
    return () => { active = false; runVersion.current++; };
  }, [loadAttempt]);

  const handleRun = async () => {
    if (running) return;
    const nodeId = selectedNode?.id;
    if (!nodeId) {
      toast.error(tr("请选择发起诊断的节点"));
      return;
    }
    const targets = parseTargets(target);
    if (targets.length === 0) {
      toast.error(tr("请输入目标地址"));
      return;
    }
    if (targets.length > MAX_TARGETS) {
      toast.error(tr("一次最多诊断 {0} 个目标", MAX_TARGETS));
      return;
    }
    const version = ++runVersion.current;
    let editForbidden = false;
    setRunning(true);
    const runs: TargetRun[] = targets.map(t => ({ target: t, status: 'pending' }));
    setItems(runs);
    const update = (index: number, patch: Partial<TargetRun>) => {
      if (version !== runVersion.current) return;
      runs[index] = { ...runs[index], ...patch };
      setItems([...runs]);
    };
    try {
      for (let i = 0; i < targets.length && version === runVersion.current; i++) {
        update(i, { status: 'running' });
        try {
          const startedAt = performance.now();
          const res = await runLookingGlass({ nodeId, type, target: targets[i] });
          if (res.code === 0 && res.data?.data) {
            const timing = res.data.data.success
              ? lookingGlassTime(type, res.data.data, performance.now() - startedAt)
              : undefined;
            update(i, { status: 'done', result: res.data, timing });
          } else {
            if (isEditForbidden(res)) editForbidden = true;
            update(i, { status: 'done', error: tr(res.msg || "诊断失败") });
          }
        } catch (error) {
          update(i, { status: 'done', error: tr("诊断失败，请重试") });
        }
      }
    } finally {
      if (version === runVersion.current) {
        setRunning(false);
        if (editForbidden) showEditForbidden();
      }
    }
  };

  const renderPingResult = (data: PingResultData, targetText: string) => {
    const target = targetText.match(/^(?:\[([^\]]+)\]|([^:]+))(?::(\d+))?$/);
    const host = data.ip ?? target?.[1] ?? target?.[2] ?? targetText;
    const port = data.port ?? Number(target?.[3] ?? 80);
    return (
      <TerminalBox resizeFromHeight={384}>
        {data.attempts?.length ? formatTcpPing(host, port, data.attempts, tr).map((line, index) => (
          <div key={index} className={line.failed ? TERM_ERR : TERM_TEXT}>{line.text}</div>
        )) : (
          <div className={data.success ? TERM_TEXT : TERM_ERR}>
            {data.errorMessage ? tr(data.errorMessage) : (data.success ? tr("TCP 连接成功") : tr("连接失败"))}
          </div>
        )}
      </TerminalBox>
    );
  };

  const renderRawOutputResult = (data: RawOutputResultData, resultType: DiagnosisType) => (
    <TerminalBox resizeFromHeight={384}>
      {data.errorMessage && <div className={TERM_ERR}>{tr(data.errorMessage)}</div>}
      {data.output && <div className={TERM_TEXT}>{resultType === 'icmp_ping' ? formatIcmpPing(data.output, tr) : data.output}</div>}
      {!data.output && !data.errorMessage && <div className={TERM_DIM}>{tr("无输出")}</div>}
    </TerminalBox>
  );

  const renderTarget = (item: TargetRun, index: number) => {
    const data = item.result?.data;
    const status = item.status === 'pending' ? tr("等待诊断")
      : item.status === 'running' ? tr("诊断中…")
      : !data?.success ? tr("失败")
      : item.timing?.text ?? tr("成功");
    const line = (
      <span className={item.status !== 'done' ? 'text-default-500' : data?.success ? '' : 'text-danger'}>
        [{index}] <span title={item.timing?.title}>{status}</span> {tr("地址：")}{item.target}{item.error && tr("（{0}）", item.error)}
      </span>
    );
    if (!item.result) return <div key={item.target}>{line}</div>;
    const result = item.result;
    return (
      <details key={item.target}>
        <summary className="cursor-pointer hover:underline" title={tr("查看诊断明细")}>{line}</summary>
        {result.type === 'ping' ? renderPingResult(result.data, result.target) : renderRawOutputResult(result.data, result.type)}
      </details>
    );
  };

  const heading = group?.direction === 'inbound' ? tr("入口诊断 (Inbound)")
    : group?.direction === 'outbound' || group?.direction === 'chain' ? tr("出口诊断 (Outbounds)")
    : group?.direction === 'both' ? tr("入口＋出口诊断 (Inbound / Outbound)") : tr("节点诊断 (LookingGlass)");

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full [html.dark:not(.theme-transparent)_&]:bg-[#141414]!" shadow="none">
        <CardHeader className="flex-row px-6 py-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">LookingGlass</h1>
        </CardHeader>
        <CardBody className="p-6">
          <div className="settings-table-scroll border-b border-default-100">
            <Table removeWrapper aria-label={tr("LookingGlass 设备列表")}
              classNames={{
                ...HEADER_TABLE_CLASS_NAMES,
                table: "w-full table-fixed min-w-[420px]",
                th: `${HEADER_TABLE_CLASS_NAMES.th} px-4 !rounded-b-none border-b border-default-100`,
                td: `${HEADER_TABLE_CLASS_NAMES.td} px-4`,
              }}>
              <TableHeader>
                <TableColumn className="w-[28.85%]">{tr("名称")}</TableColumn>
                <TableColumn className="w-[28.85%]">{tr("类型")}</TableColumn>
                <TableColumn>{tr("在线设备")}</TableColumn>
              </TableHeader>
              <TableBody items={rows} emptyContent={nodeListStatus === 'error' ? (
                <div className="py-12">
                  <InlineError message={tr("设备列表加载失败")} onRetry={() => {
                    setNodeListStatus('loading');
                    setLoadAttempt(attempt => attempt + 1);
                  }} />
                </div>
              ) : <EmptyState loading={nodeListStatus === 'loading'} />}>
                {row => (
                  <TableRow key={row.key}>
                    <TableCell><span className="whitespace-normal break-all">{row.name}</span></TableCell>
                    <TableCell>{row.type}</TableCell>
                    <TableCell>
                      <div className="flex flex-wrap gap-2">
                        {row.online.length === 0 && <span className="text-default-400">—</span>}
                        {row.online.map(node => (
                          <Button key={node.id} size="sm" variant="light" color="primary"
                            className="looking-glass-device max-w-full" title={tr("发起诊断：{0}", node.name)}
                            aria-label={tr("发起诊断：{0}", node.name)}
                            onPress={() => {
                              setSelection({ node, group: row.group });
                              setItems([]);
                            }}>
                            <span className="truncate">{node.name}</span>
                          </Button>
                        ))}
                      </div>
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </div>
        </CardBody>
      </Card>

      <Modal isOpen={!!selectedNode && !items.length} onOpenChange={open => {
        if (!open) {
          runVersion.current++;
          setRunning(false);
          setSelection(null);
        }
      }}
        size="2xl" scrollBehavior="inside" placement="center" backdrop="opaque">
        <ModalContent>
          <ModalHeader className="break-all">{tr("发起诊断 ·")} {selectedNode?.name}</ModalHeader>
          <ModalBody className="pb-6">
            <div className="dialog-form space-y-4">
              <Select
                size="sm"
                labelPlacement="outside-top"
                label={tr("诊断类型")}
                listboxProps={{ emptyContent: <EmptyState compact /> }}
                selectedKeys={[type]}
                onSelectionChange={(keys) => {
                  const selectedKey = Array.from(keys)[0] as DiagnosisType;
                  if (selectedKey) {
                    setType(selectedKey);
                  }
                }}
                variant="bordered"
                isDisabled={running}
                disallowEmptySelection
              >
                <SelectItem key="icmp_ping">ICMP Ping</SelectItem>
                <SelectItem key="ping">TCP Ping</SelectItem>
                <SelectItem key="traceroute">Traceroute</SelectItem>
                <SelectItem key="mtr">MTR</SelectItem>
                <SelectItem key="dns">{tr("DNS 查询")}</SelectItem>
              </Select>

              <Textarea
                size="sm"
                labelPlacement="outside-top"
                autoComplete="off"
                label={tr("目标地址")}
                placeholder={tr("{0}，可填多个，一行一个", TARGET_PLACEHOLDERS[type])}
                value={target}
                onValueChange={setTarget}
                variant="bordered"
                isDisabled={running}
                disableAutosize
                rows={3}
                classNames={{ inputWrapper: 'p-0', input: 'h-[4.5rem] min-h-[calc(2rem-4px)] resize-y px-2 py-1' }}
                onKeyDown={(e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) handleRun(); }}
              />

              <div className="flex justify-end pt-1">
                <Button size="sm" color="primary" onPress={handleRun} isDisabled={running}>
                  {tr("开始诊断")}
                </Button>
              </div>
            </div>
          </ModalBody>
        </ModalContent>
      </Modal>

      <DiagnosisResultDialog
        isOpen={items.length > 0}
        title={tr("诊断结果 (#{0})", selectedNode?.id)}
        onOpenChange={open => {
          if (!open) {
            runVersion.current++;
            setRunning(false);
            setItems([]);
          }
        }}
      >
        <div className="space-y-5">
          <section className="text-foreground">
            <h3 className="mb-2 text-base font-semibold">{heading}</h3>
            <DiagnosisGroup name={group?.name ?? tr("未分组")} groupId={group?.id} rows={[{
              key: String(selectedNode?.id),
              name: selectedNode?.name ?? '',
              details: (
                <>
                  <div role="status">{tr("目标地址数：")}{items.filter(item => item.result?.data.success).length}/{items.length}</div>
                  {items.map(renderTarget)}
                </>
              ),
            }]} />
          </section>
          <DiagnosisPanelFeedback stats={stats} />
        </div>
      </DiagnosisResultDialog>
    </div>
  );
}
