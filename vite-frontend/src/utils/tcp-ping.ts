import type { PingAttempt } from "@/components/tcp-ping-diagnosis";

export function formatTcpPing(host: string, port: number, attempts: PingAttempt[], translate?: (source: string, ...values: unknown[]) => string) {
  const addr = host.includes(":") ? `[${host}]:${port}` : `${host}:${port}`;
  const lines = [{ text: `TCP PING ${addr}`, failed: false }];
  const times: number[] = [];
  let connected = 0;
  for (const { seq, success, timeMs, error } of attempts) {
    const prefix = `${translate ? translate("来自 {0} 的回复", addr) : "from " + addr}: tcp_seq=${seq - 1}`;
    if (!success) {
      lines.push({ text: `${prefix} ${translate ? translate("失败") : "failed"}${error ? ": " + (translate ? translate(error) : error) : ""}`, failed: true });
      continue;
    }
    connected++;
    const timed = timeMs !== undefined && Number.isFinite(timeMs);
    if (timed) times.push(timeMs);
    lines.push({ text: `${prefix} ${timed ? "time=" + timeMs.toFixed(3) + " ms" : translate ? translate("已连接") : "connected"}`, failed: false });
  }

  const loss = (attempts.length - connected) * 100 / attempts.length;
  lines.push({ text: `--- ${translate ? translate("{0} 的 TCP Ping 统计", addr) : addr + " tcp ping statistics"} ---`, failed: false });
  lines.push({ text: translate ? translate("尝试连接 {0} 次，成功 {1} 次，失败率 {2}%", attempts.length, connected, loss.toFixed(1)) : `${attempts.length} connections attempted, ${connected} succeeded, ${loss.toFixed(1)}% failed`, failed: false });
  if (times.length) {
    const avg = times.reduce((sum, t) => sum + t, 0) / times.length;
    const stddev = Math.sqrt(times.reduce((sum, t) => sum + (t - avg) ** 2, 0) / times.length);
    const stats = [Math.min(...times), avg, Math.max(...times), stddev].map(t => t.toFixed(3));
    lines.push({ text: `${translate ? translate("连接耗时 最小/平均/最大/标准差") : "connect-time min/avg/max/stddev"} = ${stats.join("/")} ms`, failed: false });
  }
  return lines;
}
