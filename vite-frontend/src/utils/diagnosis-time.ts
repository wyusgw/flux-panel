import { tr } from "../i18n/index.ts";

function roundedMilliseconds(ms?: number) {
  if (ms == null || !Number.isFinite(ms) || ms < 0) return undefined;
  return Number(ms.toFixed(2));
}

export function formatAttemptTime(ms?: number) {
  const value = roundedMilliseconds(ms);
  return value == null ? undefined : `${value} ms`;
}

export function formatDiagnosisTime(ms?: number) {
  const value = roundedMilliseconds(ms);
  return value == null ? undefined : tr("用时 {0} ms", value);
}

export function lookingGlassTime(type: string, data: { averageTime?: number; output?: string }, elapsedMs: number) {
  const average = formatDiagnosisTime(data.averageTime);
  if (average) return { text: average, title: tr("节点报告的平均用时") };

  // 只读取统计行，避免将某一次回复或某一跳的延迟当成整个目标的用时。
  const output = data.output ?? '';
  if (type === 'icmp_ping') {
    const summary = output.match(/^(?:rtt|round-trip) min\/avg\/max(?:\/\w+)?\s*=\s*[\d.]+\/([\d.]+)\/[\d./]+\s*ms\s*$/m);
    const text = formatDiagnosisTime(Number(summary?.[1]));
    if (text) return { text, title: tr("平均往返时间") };
  }
  if (type === 'dns') {
    const query = output.match(/^(?:;;\s*)?Query time:\s*([\d.]+)\s*(?:ms|msec)\s*$/im);
    const text = formatDiagnosisTime(Number(query?.[1]));
    if (text) return { text, title: tr("DNS 查询时间") };
  }
  return { text: formatDiagnosisTime(elapsedMs), title: tr("本次诊断请求总用时，包含网络传输时间") };
}
