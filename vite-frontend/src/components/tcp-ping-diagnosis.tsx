import { tr } from "../i18n/index.ts";
import { formatDiagnosisTime } from "@/utils/diagnosis-time";
import type { ReactNode } from "react";

export interface PingAttempt {
  seq: number;
  success: boolean;
  timeMs?: number;
  error?: string;
}

export interface DiagnosisResultItem {
  success: boolean;
  description: string;
  nodeName: string;
  nodeId?: string | number;
  groupId?: number | null;
  leg?: 'inbound' | 'outbound';
  targetIp: string;
  targetPort?: number;
  message?: string;
  averageTime?: number;
  packetLoss?: number;
  dispatchFailed?: boolean;
  recovered?: boolean;
  attempts?: PingAttempt[];
  timestamp?: number;
}

export interface DispatchStats {
  sent: number;
  failed: number;
  recovered: number;
}

type NodeResults = Map<string, DiagnosisResultItem[]>;

// 同一节点的每个目标对应一条诊断结果，attempts 是该目标的多次连接尝试。
function groupResults(results: DiagnosisResultItem[]) {
  const groups = new Map<string, { groupId?: number | null; name: string; nodes: NodeResults }>();
  for (const result of results) {
    const nodeKey = result.nodeId != null ? `id:${result.nodeId}` : `name:${result.nodeName}`;
    const key = result.groupId != null ? `group:${result.groupId}` : nodeKey;
    let group = groups.get(key);
    if (!group) {
      group = { groupId: result.groupId, name: result.nodeName, nodes: new Map() };
      groups.set(key, group);
    }
    const targets = group.nodes.get(nodeKey);
    if (targets) targets.push(result);
    else group.nodes.set(nodeKey, [result]);
  }
  return groups;
}

function TargetResult({ result, index }: { result: DiagnosisResultItem; index: number }) {
  const { targetIp, targetPort, averageTime, attempts, success, message } = result;
  const host = targetIp || '—';
  const address = targetPort ? `${host.includes(':') && !host.startsWith('[') ? '[' + host + ']' : host}:${targetPort}` : host;
  const status = !success ? tr(message || "连接失败")
    : formatDiagnosisTime(averageTime) || tr(message || "连接成功");
  const line = <span className={success ? '' : 'text-danger'}>[{index}] {status} {tr("地址：")}{address}</span>;

  if (!attempts?.length) return <div>{line}</div>;
  return (
    <details>
      <summary className="cursor-pointer list-none hover:underline [&::-webkit-details-marker]:hidden" title={tr("查看逐次连接详情")}>{line}</summary>
      <div className="my-1 max-h-48 overflow-auto rounded bg-default-50 p-2 text-xs leading-relaxed">
        {attempts.map(attempt => (
          <div key={attempt.seq} className={attempt.success ? '' : 'text-danger'}>
            #{attempt.seq} {attempt.success ? (attempt.timeMs != null ? `${attempt.timeMs} ms` : tr("连接成功")) : tr(attempt.error || "连接失败")}
          </div>
        ))}
      </div>
    </details>
  );
}

export function DiagnosisGroup({ name, groupId, rows, emptyText }: {
  name: string;
  groupId?: number | null;
  rows: { key: string; name: string; details: ReactNode }[];
  emptyText?: string;
}) {
  return (
    <div className="overflow-hidden rounded-lg border border-default-200">
      {(name || groupId != null) && (
        <div className="flex items-center justify-between gap-3 border-b border-default-200 px-3 py-2">
          <span className="text-sm font-semibold [overflow-wrap:anywhere]">{name || '—'}</span>
          {groupId != null && <span className="shrink-0 rounded border border-primary/40 bg-primary/10 px-1.5 py-0.5 text-xs text-primary">GID: {groupId}</span>}
        </div>
      )}
      {rows.length ? (
        <div className="m-2 overflow-hidden rounded-md border border-default-200">
          <table className="w-full table-fixed text-left text-sm leading-relaxed [overflow-wrap:anywhere]">
            <thead className="bg-default-50">
              <tr>
                <th scope="col" className="w-1/4 border-r border-default-200 p-2 font-semibold sm:w-[13%]">{tr("名称")}</th>
                <th scope="col" className="p-2 font-semibold">{tr("诊断结果详情")}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map(row => (
                <tr key={row.key} className="border-t border-default-200">
                  <th scope="row" className="border-r border-default-200 p-2 font-normal">{row.name}</th>
                  <td className="p-2 font-mono">{row.details}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <div className="px-3 py-2 text-sm text-default-500">{emptyText}</div>}
    </div>
  );
}

export function DiagnosisLeg({
  title, subtitle, results, emptyText = tr("无数据"), resolveGroupName, placeholder,
}: {
  title: string;
  subtitle: string;
  results: DiagnosisResultItem[];
  emptyText?: string;
  resolveGroupName?: (groupId: number) => string | undefined;
  placeholder?: { name: string; groupId?: number | null };
}) {
  const groups = groupResults(results);
  if (!groups.size) groups.set('empty', { name: placeholder?.name ?? '', groupId: placeholder?.groupId, nodes: new Map() });
  return (
    <section className="text-foreground">
      <h3 className="mb-2 text-base font-semibold">{title} ({subtitle})</h3>
      <div className="space-y-3">
        {Array.from(groups, ([key, { groupId, name: fallback, nodes }]) => {
          const name = groupId == null ? fallback : resolveGroupName?.(groupId)
            || (groupId === placeholder?.groupId && placeholder.name) || fallback;
          const rows = Array.from(nodes, ([nodeKey, targets]) => ({
            key: nodeKey,
            name: targets[0].nodeName,
            details: (
              <>
                <div>{tr("目标地址数：")}{targets.filter(target => target.success).length}/{targets.length}</div>
                {targets.map((result, index) => <TargetResult key={index} result={result} index={index} />)}
              </>
            ),
          }));
          return <DiagnosisGroup key={key} name={name} groupId={groupId} rows={rows} emptyText={emptyText} />;
        })}
      </div>
    </section>
  );
}

export function DiagnosisPanelFeedback({ stats }: { stats?: DispatchStats }) {
  return (
    <section className="text-foreground">
      <h3 className="mb-2 text-base font-semibold">{tr("面板反馈 (Backend)")}</h3>
      <div className="rounded-lg border border-default-200 p-2 font-mono text-sm leading-relaxed">
        <div>{tr("发出任务")} {stats?.sent ?? 0}</div>
        <div>{tr("发出失败")} {stats?.failed ?? 0}</div>
        <div>{tr("回收任务")} {stats?.recovered ?? 0}</div>
      </div>
    </section>
  );
}
