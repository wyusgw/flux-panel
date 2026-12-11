import { useEffect, useRef, type KeyboardEvent, type PointerEvent, type ReactNode } from "react";
import { ModalHeader as HeroHeader, useModalContext } from "@heroui/modal";

export { Modal, ModalContent, ModalBody, ModalFooter, useDisclosure } from "@heroui/modal";

type Point = { x: number; y: number };
const origin = { x: 0, y: 0 };
const steps: Record<string, Point> = {
  ArrowLeft: { x: -24, y: 0 }, ArrowRight: { x: 24, y: 0 },
  ArrowUp: { x: 0, y: -24 }, ArrowDown: { x: 0, y: 24 },
};

export function ModalHeader({ children, className = "", hideGrip = false }: { children: ReactNode; className?: string; hideGrip?: boolean }) {
  const header = useRef<HTMLElement>(null);
  const position = useRef<Point>(origin);
  const drag = useRef<{ pointerId: number; start: Point; position: Point } | null>(null);
  const { hideCloseButton } = useModalContext();

  function move(next: Point) {
    const dialog = header.current?.closest<HTMLElement>('[role="dialog"]');
    if (!dialog) return;
    const rect = dialog.getBoundingClientRect();
    const viewport = window.visualViewport;
    const left = viewport?.offsetLeft ?? 0;
    const top = viewport?.offsetTop ?? 0;
    const right = left + (viewport?.width ?? window.innerWidth);
    const bottom = top + (viewport?.height ?? window.innerHeight);
    // Keep the original placement reachable, including edge-aligned drawers.
    const current = position.current;
    const clamp = (value: number, min: number, max: number) =>
      Math.max(Math.min(0, min), Math.min(Math.max(0, max), value));
    const x = clamp(next.x, current.x + left - rect.left, current.x + right - rect.right);
    const y = clamp(next.y, current.y + top - rect.top, current.y + bottom - rect.bottom);
    position.current = { x, y };
    dialog.style.translate = x || y ? `${x}px ${y}px` : "";
  }

  useEffect(() => {
    const dialog = header.current?.closest<HTMLElement>('[role="dialog"]');
    if (!dialog) return;
    const keepVisible = () => {
      if (position.current.x || position.current.y) move(position.current);
    };
    const observer = new ResizeObserver(keepVisible);
    observer.observe(dialog);
    window.addEventListener("resize", keepVisible);
    const viewport = window.visualViewport;
    viewport?.addEventListener("resize", keepVisible);
    return () => {
      observer.disconnect();
      window.removeEventListener("resize", keepVisible);
      viewport?.removeEventListener("resize", keepVisible);
      dialog.style.translate = "";
    };
  }, []);

  function startDrag(event: PointerEvent<HTMLElement>) {
    if (!event.isPrimary || event.button !== 0) return;
    const control = (event.target as Element).closest('button, a, input, textarea, select, label, [role="button"]');
    if (control && !control.hasAttribute("data-window-grip")) return;
    drag.current = { pointerId: event.pointerId, start: { x: event.clientX, y: event.clientY }, position: position.current };
    event.currentTarget.setPointerCapture(event.pointerId);
  }

  function moveDrag(event: PointerEvent<HTMLElement>) {
    const initial = drag.current;
    if (initial?.pointerId !== event.pointerId) return;
    move({ x: initial.position.x + event.clientX - initial.start.x, y: initial.position.y + event.clientY - initial.start.y });
  }

  function moveWithKeyboard(event: KeyboardEvent<HTMLElement>) {
    const step = steps[event.key];
    if (!step && event.key !== "Home") return;
    event.preventDefault();
    move(step ? { x: position.current.x + step.x, y: position.current.y + step.y } : origin);
  }

  return (
    <HeroHeader ref={header} className={`relative group/window touch-none cursor-move select-none ${className}`}
      style={hideGrip ? undefined : { paddingRight: hideCloseButton ? 48 : 72 }}
      tabIndex={hideGrip ? 0 : undefined}
      onKeyDown={hideGrip ? moveWithKeyboard : undefined}
      onPointerDown={startDrag} onPointerMove={moveDrag} onLostPointerCapture={() => { drag.current = null; }}>
      {children}
      {!hideGrip && <button type="button" data-window-grip aria-label="移动窗口，使用方向键移动，Home 键复位" title="拖动窗口"
        className={`absolute top-1/2 -translate-y-1/2 ${hideCloseButton ? "right-4" : "right-10"} flex size-6 cursor-move items-center justify-center rounded text-default-500 [@media(hover:hover)]:opacity-0 group-hover/window:opacity-100 focus-visible:opacity-100 focus-visible:outline focus-visible:outline-primary`}
        onKeyDown={moveWithKeyboard} />}
    </HeroHeader>
  );
}
