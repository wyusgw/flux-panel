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

// batchDeleteDeviceGroup returns code 0 for both complete and partial success.
// Only the partial result includes a count and the last failure reason in data.
export function deviceDeletionWarning(data: unknown, translate: typeof tr) {
  if (typeof data !== "string") return null;
  const match = /^成功删除 (\d+) \/ (\d+) 个设备，其余未能删除：(.*)$/s.exec(data);
  if (!match) return null;
  const [, deleted, total, reason] = match;
  return {
    title: translate("已删除 {0} / {1} 个设备", deleted, total),
    message: translate("其余设备删除失败，最后一条错误：{0}", translate(!reason || reason === "null" ? "未知错误" : reason)),
  };
}
