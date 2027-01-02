import { forwardRef, useEffect, useRef, type KeyboardEvent, type PointerEvent, type ReactNode } from "react";
import { InfoCircleFilled, ExclamationCircleFilled } from "./ant-icons";
import { ToastErrorIcon, ToastSuccessIcon } from "./toast-icons";
import { Modal as HeroModal, ModalHeader as HeroHeader, useModalContext, type ModalProps } from "@heroui/modal";
import { InsideModal } from "./modal-layer";

export { ModalContent, ModalBody, ModalFooter, useDisclosure } from "@heroui/modal";

export const Modal = forwardRef<HTMLDivElement, ModalProps>(function Modal(props, ref) {
  return (
    <InsideModal.Provider value={true}>
      <HeroModal {...props} ref={ref} />
    </InsideModal.Provider>
  );
});

type Point = { x: number; y: number };
const origin = { x: 0, y: 0 };
const steps: Record<string, Point> = {
  ArrowLeft: { x: -24, y: 0 }, ArrowRight: { x: 24, y: 0 },
  ArrowUp: { x: 0, y: -24 }, ArrowDown: { x: 0, y: 24 },
};

export function useDialogDrag() {
  const header = useRef<HTMLElement>(null);
  const position = useRef<Point>(origin);
  const drag = useRef<{ pointerId: number; start: Point; position: Point } | null>(null);

  function move(next: Point) {
    const dialog = header.current?.closest<HTMLElement>('dialog, [role="dialog"]');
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
    const dialog = header.current?.closest<HTMLElement>('dialog, [role="dialog"]');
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
    if (control) return;
    drag.current = { pointerId: event.pointerId, start: { x: event.clientX, y: event.clientY }, position: position.current };
    event.currentTarget.setPointerCapture(event.pointerId);
  }

  function moveDrag(event: PointerEvent<HTMLElement>) {
    const initial = drag.current;
    if (initial?.pointerId !== event.pointerId) return;
    move({ x: initial.position.x + event.clientX - initial.start.x, y: initial.position.y + event.clientY - initial.start.y });
  }

  function moveWithKeyboard(event: KeyboardEvent<HTMLElement>) {
    if (event.target !== event.currentTarget) return;
    const step = steps[event.key];
    if (!step && event.key !== "Home") return;
    event.preventDefault();
    move(step ? { x: position.current.x + step.x, y: position.current.y + step.y } : origin);
  }

  return {
    ref: header,
    tabIndex: 0,
    onKeyDown: moveWithKeyboard,
    onPointerDown: startDrag,
    onPointerMove: moveDrag,
    onLostPointerCapture: () => { drag.current = null; },
  };
}

export function ModalHeader({ children, className = "" }: { children: ReactNode; className?: string }) {
  const { hideCloseButton } = useModalContext();
  const dragProps = useDialogDrag();
  return (
    <HeroHeader {...dragProps} className={`dialog-drag-header relative touch-none cursor-move select-none focus-visible:underline ${className}`}
      style={hideCloseButton ? undefined : { paddingRight: 48 }}>
      {children}
    </HeroHeader>
  );
}

type NoticeKind = "info" | "confirm" | "success" | "error";

// Native error dialogs can sit above an open form without joining its modal context.
export function NoticeHeading({ children, kind, id }: { children: ReactNode; kind: NoticeKind; id?: string }) {
  return (
    <>
      <span className="grid size-6 shrink-0 place-items-center" aria-hidden="true">
        {kind === "error" ? <ToastErrorIcon /> : kind === "success" ? <ToastSuccessIcon /> : kind === "confirm"
          ? <ExclamationCircleFilled className="size-[22px] text-[#d89614]" />
          : <InfoCircleFilled className="size-[22px] text-[#6f9bff] dark:text-[#1768dc]" />}
      </span>
      <h2 id={id} className="min-w-0 font-semibold">{children}</h2>
    </>
  );
}

export function NoticeHeader({ children, kind = "info" }: { children: ReactNode; kind?: NoticeKind }) {
  return (
    <ModalHeader className="flex items-start gap-2.5">
      <NoticeHeading kind={kind}>{children}</NoticeHeading>
    </ModalHeader>
  );
}
