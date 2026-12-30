import { getUserIdFromToken } from "./jwt.ts";

export type EditorKind = "forward" | "deviceGroup";

// 浏览器禁用存储或空间不足时，仍能在当前页面内恢复草稿。
const fallback = new Map<string, string | null>();

export function jsonDraft(kind: EditorKind, id: number) {
  const userId = getUserIdFromToken(localStorage.getItem("token") ?? "");
  const key = `advanced-json:${userId}:${kind}:${id}`;

  function read() {
    if (fallback.has(key)) return fallback.get(key) ?? null;
    try {
      return sessionStorage.getItem(key);
    } catch {
      return null;
    }
  }

  function write(text: string | null) {
    try {
      if (text === null) sessionStorage.removeItem(key);
      else sessionStorage.setItem(key, text);
      fallback.delete(key);
    } catch {
      fallback.set(key, text);
    }
  }

  return {
    read,
    change(text: string, original: string) {
      write(text === original ? null : text);
    },
    saved(submitted: string) {
      // 保存请求期间可能又编辑了内容，只清除本次提交的版本。
      if (read() === submitted) write(null);
    },
  };
}
