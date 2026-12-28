import { InlineError } from "@/components/error-notice";
import { locale, tr } from "../i18n/index.ts";
import { useState, useEffect, useCallback } from "react";
import { Modal, ModalContent, ModalHeader, ModalBody } from "@/components/draggable-modal";
import {
  Table,
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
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
  return new Date(timestamp).toLocaleString(locale);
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
        : { error: tr((res.code !== 0 && res.msg) || "获取报错日志失败") });
    }).catch(() => {
      if (active) setLogResult({ error: tr("获取报错日志失败") });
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
        toast.error(tr(overviewRes.msg || "获取队列概览失败"));
      }
      if (healthRes.code === 0) {
        setHealth(healthRes.data || null);
      } else {
        toast.error(tr(healthRes.msg || "获取队列状态失败"));
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const pendingCount = (health?.queuedCount ?? 0) + (health?.retryingCount ?? 0) + (health?.exhaustedCount ?? 0);

  const metrics = [
    { label: tr("当前作业量"), value: health ? pendingCount : '—' },
    { label: tr("近一小时处理量"), value: health?.successLastHour ?? '—' },
    { label: health ? tr("{0}日内报错数量", health.errorLogRetentionDays) : tr("报错数量"), value: health?.errorLogCount ?? '—', action: openErrorLogs },
    { label: tr("状态"), value: health ? (health.running ? tr("执行中") : tr("异常")) : '—', running: health?.running },
  ];

  return (
    <div className="space-y-5 px-4 py-5 lg:px-6 lg:py-6">
      <section className="queue-panel" aria-labelledby="queue-overview">
        <h2 id="queue-overview" className="queue-heading">{tr("队列总览")}</h2>
        <div className="queue-metrics">
          {metrics.map(metric => {
            const Cell = metric.action ? 'button' : 'div';
            return (
              <Cell key={metric.label} className="queue-metric" onClick={metric.action}>
                <span className="text-base">{metric.label}</span>
                <span className="text-2xl tabular-nums">{loading ? '—' : metric.value}</span>
                {!loading && metric.running !== undefined && (
                  <svg aria-hidden="true" viewBox="0 0 100 100" fill="none" stroke="currentColor" strokeWidth="6"
                    className={`queue-status-mark ${metric.running ? 'text-[#97b967]' : 'text-danger'}`}>
                    <circle cx="50" cy="50" r="47" />
                    <path d={metric.running ? 'm25 50 16 16 31-32' : 'm34 34 32 32m0-32L34 66'} strokeLinecap="round" strokeLinejoin="round" />
                  </svg>
                )}
              </Cell>
            );
          })}
        </div>
      </section>

      <section className="queue-panel" aria-labelledby="queue-details">
        <h2 id="queue-details" className="queue-heading">{tr("当前作业详情")}</h2>
        <div className="overflow-x-auto">
            <Table
              removeWrapper
              aria-label={tr("当前作业详情")}
              classNames={{ table: "queue-table w-full table-fixed", th: "queue-column", td: "queue-cell" }}
            >
              <TableHeader>
                <TableColumn>{tr("队列名称")}</TableColumn>
                <TableColumn>{tr("作业量")}</TableColumn>
                <TableColumn>{tr("任务量")}</TableColumn>
                <TableColumn align="end">{tr("占用时间")}</TableColumn>
              </TableHeader>
              <TableBody items={loading ? [] : overview} emptyContent={<EmptyState loading={loading} text={tr("暂无队列数据")} />}>
                {(row: QueueOverviewRow) => (
                  <TableRow key={row.key}>
                    <TableCell><span className="text-default-600">{tr(row.label)}</span></TableCell>
                    <TableCell>
                      <span className={`font-mono ${row.exhaustedCount > 0 ? 'text-danger-600' : 'text-default-500'}`} title={row.exhaustedCount > 0 ? tr("{0} 个已达重试上限", row.exhaustedCount) : undefined}>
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
      </section>

      <Modal isOpen={errorLogsModalOpen} onOpenChange={setErrorLogsModalOpen} size="3xl" scrollBehavior="inside" backdrop="opaque" placement="center">
        <ModalContent className="queue-panel">
          {() => (
            <>
              <ModalHeader className="queue-heading flex flex-wrap items-baseline gap-x-3 gap-y-1">
                <h2 className="text-lg font-normal">{health ? tr("{0}日内报错详情", health.errorLogRetentionDays) : tr("报错详情")}</h2>
                {logResult && 'logs' in logResult && (
                  <span className="text-small text-default-500 font-normal">
                    {logResult.logs.length >= 200 ? tr("显示最近 200 条") : tr("共 {0} 条", logResult.logs.length)}
                  </span>
                )}
              </ModalHeader>
              <ModalBody className="queue-panel overflow-auto! p-0!">
                {!logResult ? (
                  <EmptyState loading className="py-8" />
                ) : 'error' in logResult ? (
                  <div className="px-4 py-7"><InlineError message={logResult.error} /></div>
                ) : logResult.logs.length === 0 ? (
                  <EmptyState text={tr("暂无报错记录，一切正常")} className="py-8" />
                ) : (
                  <table className="queue-table w-full table-fixed text-left" aria-label={tr("报错详情")}>
                    <thead>
                      <tr>
                        <th scope="col" className="queue-column w-1/4">{tr("任务类型")}</th>
                        <th scope="col" className="queue-column w-1/4">{tr("报错时间")}</th>
                        <th scope="col" className="queue-column">{tr("错误详情")}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {logResult.logs.map(log => (
                        <tr key={log.id}>
                          <td className="queue-cell [overflow-wrap:anywhere]">{tr(log.taskTypeLabel || log.taskType)}</td>
                          <td className="queue-cell tabular-nums">{formatDate(log.createdTime)}</td>
                          <td className="queue-cell whitespace-pre-wrap [overflow-wrap:anywhere]">{log.error ? tr(log.error) : '—'}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </ModalBody>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
