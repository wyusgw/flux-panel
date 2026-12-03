import { useState, useEffect, useCallback } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Modal, ModalContent, ModalHeader, ModalBody } from "@/components/draggable-modal";
import {
  Table,
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Spinner } from "@heroui/spinner";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { StatCell } from "@/components/stat-cell";
import { getTaskQueueHealth, getTaskQueueOverview, getTaskQueueErrorLogs } from "@/api";

interface TaskErrorLogItem {
  id: number;
  taskType: string;
  taskTypeLabel: string;
  error: string | null;
  createdTime: number;
}

interface QueueOverviewRow {
  key: string;
  label: string;
  queuedCount: number;
  retryingCount: number;
  exhaustedCount: number;
  successLastHour: number;
  oldestWaitMs: number;
  lastError: string | null;
  lastActiveTime: number | null;
}

interface TaskQueueHealth {
  running: boolean;
  serviceStartTime: number;
  lastSweepTime: number | null;
  queuedCount: number;
  retryingCount: number;
  exhaustedCount: number;
  successLastHour: number;
  errorLogCount: number;
  errorLogRetentionDays: number;
}

const formatDate = (timestamp?: number): string => {
  if (!timestamp) return '-';
  return new Date(timestamp).toLocaleString();
};

// 占用时间：最早一条未完成作业已等待的时长，如 0s / 45s / 3m 12s / 2h 5m
const formatWait = (ms?: number): string => {
  const total = Math.max(0, Math.floor((ms || 0) / 1000));
  if (total < 60) return `${total}s`;
  const m = Math.floor(total / 60);
  if (total < 3600) return `${m}m ${total % 60}s`;
  return `${Math.floor(total / 3600)}h ${m % 60}m`;
};

export default function TaskQueuePage() {
  const [loading, setLoading] = useState(true);
  const [health, setHealth] = useState<TaskQueueHealth | null>(null);
  const [overview, setOverview] = useState<QueueOverviewRow[]>([]);
  const [errorLogsModalOpen, setErrorLogsModalOpen] = useState(false);
  const [logResult, setLogResult] = useState<{ logs: TaskErrorLogItem[] } | { error: string } | null>(null);

  const openErrorLogs = () => {
    setLogResult(null);
    setErrorLogsModalOpen(true);
  };

  useEffect(() => {
    if (!errorLogsModalOpen) return;
    let active = true;
    getTaskQueueErrorLogs().then(res => {
      if (!active) return;
      setLogResult(res.code === 0 && Array.isArray(res.data)
        ? { logs: res.data }
        : { error: res.code !== 0 && res.msg || '获取报错日志失败' });
    }).catch(() => {
      if (active) setLogResult({ error: '获取报错日志失败' });
    });
    return () => { active = false; };
  }, [errorLogsModalOpen]);

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [healthRes, overviewRes] = await Promise.all([
        getTaskQueueHealth(), getTaskQueueOverview()
      ]);
      if (overviewRes.code === 0) {
        setOverview(overviewRes.data || []);
      } else {
        toast.error(overviewRes.msg || '获取队列概览失败');
      }
      if (healthRes.code === 0) {
        setHealth(healthRes.data || null);
      } else {
        toast.error(healthRes.msg || '获取队列状态失败');
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error('加载数据失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const pendingCount = (health?.queuedCount ?? 0) + (health?.retryingCount ?? 0) + (health?.exhaustedCount ?? 0);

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
      <Card className="management-table-card mb-5">
        <CardHeader className="px-6 py-4 border-b border-default-100"><h2 className="text-sm font-semibold">队列概览</h2></CardHeader>
        <CardBody className="p-0">
          <div className="grid grid-cols-2">
            <StatCell
              label="队列总状态"
              value={health ? (
                <span className="inline-flex items-center gap-2">
                  <span className={`inline-block w-2 h-2 rounded-full ${health.running ? 'bg-success-500' : 'bg-danger-500'}`} />
                  {health.running ? '运行中' : '异常'}
                </span>
              ) : '—'}
              valueTone={health && !health.running ? 'danger' : 'default'}
            />
            <StatCell label="待处理" value={pendingCount} />
            <StatCell label="近一小时成功" value={health?.successLastHour ?? 0} valueTone={(health?.successLastHour ?? 0) > 0 ? 'success' : 'default'} />
            <StatCell label={`${health?.errorLogRetentionDays ?? 7}日内报错数量`} value={health?.errorLogCount ?? 0} valueTone={(health?.errorLogCount ?? 0) > 0 ? 'warning' : 'default'} onClick={openErrorLogs} />
          </div>
        </CardBody>
      </Card>

      <Card className="management-table-card mb-5">
        <CardHeader className="px-6 py-4 border-b border-default-100"><h2 className="text-sm font-semibold">当前作业详情</h2></CardHeader>
        <CardBody className="p-0">
          <div className="settings-table-scroll">
            <Table
              removeWrapper
              aria-label="当前作业详情"
              classNames={{ base: "w-full", th: "management-table-heading", td: "management-table-cell" }}
            >
              <TableHeader>
                <TableColumn>队列名称</TableColumn>
                <TableColumn>作业量</TableColumn>
                <TableColumn>任务量</TableColumn>
                <TableColumn align="end">占用时间</TableColumn>
              </TableHeader>
              <TableBody items={overview} emptyContent={<EmptyState text="暂无队列数据" />}>
                {(row: QueueOverviewRow) => (
                  <TableRow key={row.key}>
                    <TableCell><span className="text-default-600">{row.label}</span></TableCell>
                    <TableCell>
                      <span className={`font-mono ${row.exhaustedCount > 0 ? 'text-danger-600' : 'text-default-500'}`} title={row.exhaustedCount > 0 ? `${row.exhaustedCount} 个已达重试上限` : undefined}>
                        {row.queuedCount + row.retryingCount + row.exhaustedCount}
                      </span>
                    </TableCell>
                    <TableCell><span className="font-mono text-default-500">{row.successLastHour}</span></TableCell>
                    <TableCell><span className="font-mono text-default-500 block text-right">{formatWait(row.oldestWaitMs)}</span></TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </div>
        </CardBody>
      </Card>

      <Modal isOpen={errorLogsModalOpen} onOpenChange={setErrorLogsModalOpen} size="3xl" scrollBehavior="inside" backdrop="opaque" placement="center">
        <ModalContent>
          {() => (
            <>
              <ModalHeader className="flex flex-col gap-1">
                <h2 className="text-base font-semibold">{health?.errorLogRetentionDays ?? 7}日内报错详情</h2>
                {logResult && 'logs' in logResult && (
                  <span className="text-small text-default-500 font-normal">
                    {logResult.logs.length >= 200 ? '显示最近 200 条' : `共 ${logResult.logs.length} 条`}
                  </span>
                )}
              </ModalHeader>
              <ModalBody className="pb-6">
                {!logResult ? (
                  <div className="flex justify-center py-8"><Spinner size="sm" /></div>
                ) : 'error' in logResult ? (
                  <div role="alert" className="text-sm text-danger">{logResult.error}</div>
                ) : logResult.logs.length === 0 ? (
                  <div className="text-xs text-default-400 border border-default-200 rounded-lg px-4 py-3">暂无报错记录，一切正常</div>
                ) : (
                  <div className="space-y-2">
                    {logResult.logs.map((log) => (
                      <div key={log.id} className="border border-default-200 rounded-lg px-4 py-3">
                        <div className="flex items-center gap-2 flex-wrap">
                          <span className="text-sm font-medium text-foreground">{log.taskTypeLabel}</span>
                          <span className="text-xs text-default-400">{formatDate(log.createdTime)}</span>
                        </div>
                        <p className="text-sm text-foreground whitespace-pre-wrap break-all mt-2">{log.error || '—'}</p>
                      </div>
                    ))}
                  </div>
                )}
              </ModalBody>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
