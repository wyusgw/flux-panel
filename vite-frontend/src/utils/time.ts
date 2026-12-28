import { locale, tr } from "../i18n/index.ts";
// 到期时间等时间戳没有配置时，后端存的是 0（或空）。0、负数以及早于 2000 年的值一律视为「没配置」。
const MIN_VALID_TIME = Date.UTC(2000, 0, 1);

export const isTimeConfigured = (timestamp?: number | null): timestamp is number =>
  typeof timestamp === 'number' && Number.isFinite(timestamp) && timestamp >= MIN_VALID_TIME;

// 到期时间的显示：没配置（为空或留空）时显示时间戳 0 对应的 1970/1/1 上午8:00:00（东八区），
// 个人中心的套餐失效和转发规则页信息条共用
export const formatExpiryTime = (timestamp?: number | null): string =>
  isTimeConfigured(timestamp)
    ? new Date(timestamp).toLocaleString(locale, { hour12: true })
    : tr("1970/1/1 上午8:00:00");

export const daysInMonth = (date = new Date()): number =>
  new Date(date.getFullYear(), date.getMonth() + 1, 0).getDate();

// The dashboard returns M月 for monthly points and M/D for daily points.
export function formatRechargeTrendLabel(label: string, language = locale): string {
  const monthly = /^(1[0-2]|[1-9])月$/.exec(label);
  if (!monthly) return label;
  return new Date(2000, Number(monthly[1]) - 1, 1).toLocaleDateString(language, { month: "long" });
}
