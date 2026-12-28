import { tr } from "../i18n/index.ts";
import { useRef, type KeyboardEvent, type PointerEvent } from "react";

export function ResizeHandle({ label, onResize }: {
  label: string;
  onResize: (height: number | undefined) => void;
}) {
  const drag = useRef<{ height: number; startY: number; lastY: number } | null>(null);

  const startResize = (event: PointerEvent<HTMLButtonElement>) => {
    const target = event.currentTarget.closest<HTMLElement>('[data-resize-target]');
    if (!target || !event.isPrimary || event.button !== 0) return;
    drag.current = { height: target.offsetHeight, startY: event.clientY, lastY: event.clientY };
    event.currentTarget.setPointerCapture(event.pointerId);
  };

  const moveResize = (event: PointerEvent<HTMLButtonElement>) => {
    const start = drag.current;
    if (!start || start.lastY === event.clientY || !event.currentTarget.hasPointerCapture(event.pointerId)) return;
    start.lastY = event.clientY;
    onResize(Math.max(0, start.height + event.clientY - start.startY));
  };

  const resizeWithKeyboard = (event: KeyboardEvent<HTMLButtonElement>) => {
    if (event.key === 'Home') {
      event.preventDefault();
      onResize(undefined);
      return;
    }
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
    const target = event.currentTarget.closest<HTMLElement>('[data-resize-target]');
    if (!target) return;
    event.preventDefault();
    onResize(Math.max(0, target.offsetHeight + (event.key === 'ArrowUp' ? -24 : 24)));
  };

  return (
    <button
      type="button"
      aria-label={tr("{0}，使用上下方向键调整，Home 键恢复", label)}
      className="diagnosis-resize-handle absolute right-0 bottom-0 size-6 touch-none cursor-ns-resize select-none rounded-sm text-current opacity-60 [@media(hover:hover)]:opacity-0 group-hover/diagnosis-output:opacity-60 hover:opacity-100 focus-visible:opacity-100 focus-visible:outline focus-visible:outline-current focus-visible:-outline-offset-2"
      onPointerDown={startResize}
      onPointerMove={moveResize}
      onLostPointerCapture={() => { drag.current = null; }}
      onKeyDown={resizeWithKeyboard}
    >
      <span
        aria-hidden="true"
        className="pointer-events-none absolute right-0 bottom-0 size-3 [background:linear-gradient(135deg,transparent_57%,currentColor_57%_63%,transparent_63%_75%,currentColor_75%_81%,transparent_81%)]"
      />
    </button>
  );
}
