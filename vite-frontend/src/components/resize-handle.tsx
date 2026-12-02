import { useRef, type KeyboardEvent, type PointerEvent } from "react";

export interface ResizeSize {
  width: number;
  height: number;
}

const KEYBOARD_RESIZE = new Map<string, [number, number]>([
  ['ArrowLeft', [-24, 0]],
  ['ArrowRight', [24, 0]],
  ['ArrowUp', [0, -24]],
  ['ArrowDown', [0, 24]],
]);

export function ResizeHandle({ label, onResize }: {
  label: string;
  onResize: (size: ResizeSize | undefined) => void;
}) {
  const drag = useRef<(ResizeSize & { x: number; y: number }) | null>(null);

  const resize = (width: number, height: number) => {
    onResize({ width: Math.max(0, width), height: Math.max(0, height) });
  };

  const startResize = (event: PointerEvent<HTMLButtonElement>) => {
    const target = event.currentTarget.closest<HTMLElement>('[data-resize-target]');
    if (!target || !event.isPrimary || event.button !== 0) return;
    drag.current = { width: target.offsetWidth, height: target.offsetHeight, x: event.clientX, y: event.clientY };
    event.currentTarget.setPointerCapture(event.pointerId);
  };

  const moveResize = (event: PointerEvent<HTMLButtonElement>) => {
    const start = drag.current;
    if (!start || !event.currentTarget.hasPointerCapture(event.pointerId)) return;
    resize(start.width + event.clientX - start.x, start.height + event.clientY - start.y);
  };

  const resizeWithKeyboard = (event: KeyboardEvent<HTMLButtonElement>) => {
    if (event.key === 'Home') {
      event.preventDefault();
      onResize(undefined);
      return;
    }
    const adjustment = KEYBOARD_RESIZE.get(event.key);
    const target = event.currentTarget.closest<HTMLElement>('[data-resize-target]');
    if (!adjustment || !target) return;
    event.preventDefault();
    resize(target.offsetWidth + adjustment[0], target.offsetHeight + adjustment[1]);
  };

  return (
    <button
      type="button"
      aria-label={`${label}，使用方向键调整，Home 键恢复`}
      title={label}
      className="absolute right-0 bottom-0 flex size-6 touch-none cursor-nwse-resize select-none items-center justify-center rounded-sm text-current opacity-60 hover:opacity-100 focus-visible:opacity-100 focus-visible:outline focus-visible:outline-primary focus-visible:-outline-offset-2"
      onPointerDown={startResize}
      onPointerMove={moveResize}
      onLostPointerCapture={() => { drag.current = null; }}
      onKeyDown={resizeWithKeyboard}
    >
      <span aria-hidden="true" className="size-2.5 border-r-2 border-b-2 border-current" />
    </button>
  );
}
