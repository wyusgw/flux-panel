import { useState, useEffect, useCallback } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Modal, ModalContent, ModalHeader, ModalBody } from "@heroui/modal";
import {
  Table,
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Spinner } from "@heroui/spinner";
import { Button } from "@heroui/button";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { StatCell } from "@/components/stat-cell";
import { getTaskQueueHealth, getTaskQueueOverview, getTaskQueueErrorLogs, getTaskQueueList, retryTaskQueue } from "@/api";

interface TaskErrorLogItem {
  id: number;
  taskType: string;
  taskTypeLabel: string;
  error: string | null;
  createdTime: number;
}

interface PendingTask {
  id: number;
  status: string;
  manualRetryAllowed: boolean;
  taskTypeLabel: string;
  summary: string;
  nodeNames: string[];
  retryCount: number;
  lastError: string | null;
  updatedTime: number;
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
  const [errorLogs, setErrorLogs] = useState<TaskErrorLogItem[]>([]);
  const [errorLogsLoading, setErrorLogsLoading] = useState(false);
  const [tasks, setTasks] = useState<PendingTask[]>([]);
  const [taskListError, setTaskListError] = useState('');
  const [retryingId, setRetryingId] = useState<number | null>(null);

  const openErrorLogs = async () => {
    setErrorLogsModalOpen(true);
    setErrorLogsLoading(true);
    try {
      const res = await getTaskQueueErrorLogs();
      if (res.code === 0) {
        setErrorLogs(res.data || []);
      } else {
        toast.error(res.msg || '获取报错日志失败');
      }
    } catch (error) {
      console.error('获取报错日志失败:', error);
      toast.error('获取报错日志失败');
    } finally {
      setErrorLogsLoading(false);
    }
  };

  const loadData = useCallback(async (showLoading = true) => {
    if (showLoading) setLoading(true);
    try {
      const [healthRes, overviewRes, tasksRes] = await Promise.all([
        getTaskQueueHealth(), getTaskQueueOverview(), getTaskQueueList()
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
      if (tasksRes.code === 0) {
        setTasks(((tasksRes.data || []) as PendingTask[]).filter(task => task.status === 'PENDING'));
        setTaskListError('');
      } else {
        setTaskListError(tasksRes.msg || '获取待处理任务失败');
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error('加载数据失败');
    } finally {
      if (showLoading) setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const retryTask = async (id: number) => {
    if (retryingId !== null) return;
    setRetryingId(id);
    try {
      const res = await retryTaskQueue(id);
      if (res.code === 0) {
        toast.success(typeof res.data === 'string' ? res.data : res.msg || '重试完成');
      } else {
        toast.error(res.msg || '重试失败');
      }
      await loadData(false);
    } finally {
      setRetryingId(null);
    }
  };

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

      <Card className="management-table-card mb-5">
        <CardHeader className="flex justify-between px-6 py-4 border-b border-default-100">
          <h2 className="text-sm font-semibold">待处理任务</h2>
          <Button size="sm" variant="bordered" isDisabled={retryingId !== null} onPress={() => void loadData()}>刷新</Button>
        </CardHeader>
        <CardBody className="p-0">
          {taskListError ? (
            <p role="alert" className="px-6 py-4 text-sm text-danger">{taskListError}</p>
          ) : (
            <div className="settings-table-scroll">
              <Table removeWrapper aria-label="待处理任务" classNames={{ th: "management-table-heading", td: "management-table-cell" }}>
                <TableHeader>
                  <TableColumn>任务</TableColumn>
                  <TableColumn>节点</TableColumn>
                  <TableColumn>失败次数</TableColumn>
                  <TableColumn>最近错误</TableColumn>
                  <TableColumn>更新时间</TableColumn>
                  <TableColumn>操作</TableColumn>
                </TableHeader>
                <TableBody items={tasks} emptyContent={<EmptyState text="暂无待处理任务" />}>
                  {task => (
                    <TableRow key={task.id}>
                      <TableCell>
                        <div className="font-medium">#{task.id} {task.taskTypeLabel}</div>
                        {task.summary && <div className="max-w-64 break-words text-xs text-default-500">{task.summary}</div>}
                      </TableCell>
                      <TableCell>{task.nodeNames.join('、') || '—'}</TableCell>
                      <TableCell>{task.manualRetryAllowed ? task.retryCount ?? 0 : task.lastError ? '已失败' : '—'}</TableCell>
                      <TableCell><div className="max-w-96 break-words">{task.lastError || '—'}</div></TableCell>
                      <TableCell>{formatDate(task.updatedTime)}</TableCell>
                      <TableCell>
                        {task.manualRetryAllowed ? (
                          <Button size="sm" variant="bordered" isLoading={retryingId === task.id}
                            isDisabled={retryingId !== null} onPress={() => void retryTask(task.id)}>重试</Button>
                        ) : <span className="text-default-500">不可重试</span>}
                      </TableCell>
                    </TableRow>
                  )}
                </TableBody>
              </Table>
            </div>
          )}
        </CardBody>
      </Card>

      <Modal isOpen={errorLogsModalOpen} onOpenChange={setErrorLogsModalOpen} size="3xl" scrollBehavior="inside" backdrop="opaque" placement="center">
        <ModalContent>
          {() => (
            <>
              <ModalHeader className="flex flex-col gap-1">
                <h2 className="text-base font-semibold">{health?.errorLogRetentionDays ?? 7}日内报错详情</h2>
                <span className="text-small text-default-500 font-normal">
                  共 {health?.errorLogCount ?? errorLogs.length} 条{errorLogs.length >= 200 ? '，仅显示最近 200 条' : ''}
                </span>
              </ModalHeader>
              <ModalBody className="pb-6">
                {errorLogsLoading ? (
                  <div className="flex justify-center py-8"><Spinner size="sm" /></div>
                ) : errorLogs.length === 0 ? (
                  <div className="text-xs text-default-400 border border-default-200 rounded-lg px-4 py-3">暂无报错记录，一切正常</div>
                ) : (
                  <div className="space-y-2">
                    {errorLogs.map((log) => (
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
