const prefix = 'flux-probe:v1:';
export const probeKey = (userId: number) => prefix + userId;
export const isProbeKey = (key: string) => key.startsWith(prefix) && /^\d+$/.test(key.slice(prefix.length));

// 浏览器定时器的延迟上限为有符号 32 位整数。
export const maxIntervalMs = 2_147_483_647;
const validInterval = (ms: number) => Number.isInteger(ms) && ms > 0 && ms <= maxIntervalMs;

export interface ProbePreferences {
  cards: boolean;
  theme?: 'dark' | 'light';
  viewAsUser: boolean;
  foregroundMs: number;
  backgroundMs: number;
  title: 'name' | 'note' | 'ip';
  exitIps: Record<number, string>;
  notes: Record<number, string>;
  orders: Record<string, number[]>;
}

export const defaults: ProbePreferences = {
  cards: false, viewAsUser: false, foregroundMs: 2000, backgroundMs: 10000,
  title: 'ip', exitIps: {}, notes: {}, orders: {},
};

// 只允许手工填写的 IPv4 或 IPv6，不从节点配置推断出口地址。
export function isExitIp(value: string) {
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(value)) return value.split('.').every(part => Number(part) <= 255);
  if (!/^[a-fA-F\d:.]+$/.test(value) || !value.includes(':')) return false;
  try {
    return !!new URL(`http://[${value}]/`).hostname;
  } catch {
    return false;
  }
}

export function probeTitle(node: { id: number; name: string }, preferences: ProbePreferences, admin: boolean) {
  const preferred = preferences.title === 'note' ? preferences.notes[node.id]
    : preferences.title === 'ip' && admin ? preferences.exitIps[node.id] : undefined;
  return preferred || node.name || `ID: ${node.id}`;
}

export function readProbePreferences(key: string): ProbePreferences {
  try {
    const value = JSON.parse(localStorage.getItem(key) || 'null');
    if (!value || typeof value !== 'object') return defaults;
    const notes: ProbePreferences['notes'] = {};
    const orders: ProbePreferences['orders'] = {};
    const exitIps: ProbePreferences['exitIps'] = {};
    for (const [id, ip] of Object.entries(value.exitIps ?? {})) {
      if (typeof ip === 'string' && /^\d+$/.test(id) && isExitIp(ip)) exitIps[Number(id)] = ip;
    }
    for (const [id, note] of Object.entries(value.notes ?? {})) {
      if (typeof note === 'string' && /^\d+$/.test(id)) notes[Number(id)] = note;
    }
    for (const [group, ids] of Object.entries(value.orders ?? {})) {
      if (/^(\d+|unassigned)$/.test(group) && Array.isArray(ids) && ids.every(Number.isSafeInteger)) orders[group] = ids;
    }
    // 旧版仅保存一个以秒为单位的间隔，沿用为前台间隔。
    const foregroundMs = value.foregroundMs ?? (typeof value.interval === 'number' ? value.interval * 1000 : undefined);
    return {
      cards: value.cards === true,
      theme: value.theme === 'dark' || value.theme === 'light' ? value.theme : undefined,
      viewAsUser: value.viewAsUser === true,
      foregroundMs: validInterval(foregroundMs) ? foregroundMs : defaults.foregroundMs,
      backgroundMs: validInterval(value.backgroundMs) ? value.backgroundMs : defaults.backgroundMs,
      title: value.title === 'note' || value.title === 'name' ? value.title : defaults.title,
      exitIps,
      notes, orders,
    };
  } catch {
    return defaults;
  }
}

// 只调整当前可见成员的顺序；新增节点沿用服务端顺序，旧偏好不能恢复已隐藏的节点。
export function orderMembers(members: number[], roster: { id: number }[], order?: number[]) {
  if (!order?.length) return members;
  const rank = new Map(order.map((id, i) => [id, i]));
  return [...members].sort((a, b) => (rank.get(roster[a].id) ?? order.length) - (rank.get(roster[b].id) ?? order.length));
}

export function clearProbePreferences() {
  for (const key of Object.keys(localStorage)) {
    if (isProbeKey(key)) localStorage.removeItem(key);
  }
}
