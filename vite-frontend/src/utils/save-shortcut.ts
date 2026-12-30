import type { KeyboardEvent } from "react";

// 仅在绑定的编辑区域内接管保存快捷键，其他组合键保留浏览器行为。
export function saveShortcut(save?: () => void, disabled = false) {
  if (!save) return undefined;
  return (event: KeyboardEvent<HTMLElement>) => {
    if (event.defaultPrevented || event.altKey || event.shiftKey || event.ctrlKey === event.metaKey ||
        event.key.toLowerCase() !== "s" || !event.currentTarget.contains(event.target as Node)) return;
    event.preventDefault();
    event.stopPropagation();
    if (!disabled && !event.repeat && !event.nativeEvent.isComposing) save();
  };
}
