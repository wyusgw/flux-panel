import { tr } from "../i18n/index.ts";

export const PORT_RANGE_ERROR = tr("端口范围无效，请输入 1-65535 内的端口或范围，用逗号分隔");
export const PORT_RANGE_HELP = tr("可用逗号分隔单个端口和范围，例如 443,2000-3000,8080。留空默认使用 1000-65535。");

export function formatPortRange(node?: { portSta?: number; portEnd?: number; portRanges?: string | null }) {
  if (node?.portRanges) return node.portRanges;
  const start = node?.portSta ?? 1000;
  const end = node?.portEnd ?? 65535;
  return start === end ? String(start) : `${start}-${end}`;
}

// 兼容旧接口，起止端口仅描述第一段，避免将不连续的端口扩展成整个区间。
export function parsePortRange(text: string) {
  const input = text.trim().replace(/[０-９]/g, digit => String(digit.charCodeAt(0) - 0xff10));
  const ranges: [number, number][] = [];
  for (const part of (input || "1000-65535").split(/[,，、;；\n]/)) {
    const match = part.trim().match(/^(\d{1,5})(?:\s*[-－–—~～]\s*(\d{1,5}))?$/);
    if (!match) return null;
    const start = Number(match[1]);
    const end = Number(match[2] ?? match[1]);
    if (start < 1 || end > 65535 || start > end) return null;
    ranges.push([start, end]);
  }

  const merged: [number, number][] = [];
  for (const [start, end] of ranges.sort((a, b) => a[0] - b[0])) {
    const last = merged[merged.length - 1];
    if (last && start <= last[1] + 1) last[1] = Math.max(last[1], end);
    else merged.push([start, end]);
  }
  const [portSta, portEnd] = merged[0];
  const portRanges = merged.length === 1 ? "" : merged.map(([a, b]) => a === b ? String(a) : `${a}-${b}`).join(",");
  return portRanges.length <= 65535 ? { portSta, portEnd, portRanges } : null;
}
