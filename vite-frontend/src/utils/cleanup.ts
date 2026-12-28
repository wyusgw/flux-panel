import type { tr } from "../i18n/index.ts";

interface CleanupFailure {
  name: string;
  deviceName?: string | null;
  reason?: string | null;
}

export interface CleanupSummary {
  deleted: number;
  failures: string[];
  failureDetails?: CleanupFailure[];
}

export function formatCleanupFailures(summary: CleanupSummary | null, translate: typeof tr): string[] {
  const format = ({ name, deviceName, reason }: CleanupFailure) => {
    const detail = translate(reason || "未知错误");
    return deviceName == null
      ? translate("{0}：{1}", name, detail)
      : translate("{0} 的设备 {1}：{2}", name, deviceName, detail);
  };
  if (summary?.failureDetails) return summary.failureDetails.map(format);

  // Older servers only send display strings. Leave ambiguous names and unknown errors untouched.
  return (summary?.failures ?? []).map(line => {
    const match = /^([^：]+)：(.+)$/s.exec(line);
    if (!match || translate(match[2]) === match[2]) return line;
    const parts = match[1].split(" 的设备 ");
    if (parts.length > 2) return line;
    return format({ name: parts[0], deviceName: parts[1], reason: match[2] });
  });
}
