import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent, type ReactNode } from "react";
import { Button } from "@heroui/button";
import { Modal, ModalBody, ModalContent, ModalFooter, ModalHeader } from "@heroui/modal";

interface Position {
  x: number;
  y: number;
}

const CENTER: Position = { x: 0, y: 0 };
const KEYBOARD_MOVE = new Map<string, Position>([
  ['ArrowLeft', { x: -24, y: 0 }],
  ['ArrowRight', { x: 24, y: 0 }],
  ['ArrowUp', { x: 0, y: -24 }],
  ['ArrowDown', { x: 0, y: 24 }],
]);

function keepInViewport(position: Position, dialog: HTMLElement): Position {
  const viewport = window.visualViewport;
  const maxX = Math.max(0, ((viewport?.width ?? window.innerWidth) - dialog.offsetWidth) / 2 - 8);
  const maxY = Math.max(0, ((viewport?.height ?? window.innerHeight) - dialog.offsetHeight) / 2 - 8);
  const x = Math.min(maxX, Math.max(-maxX, position.x));
  const y = Math.min(maxY, Math.max(-maxY, position.y));
  return x === position.x && y === position.y ? position : { x, y };
}

export function DiagnosisResultDialog({ isOpen, onOpenChange, title, children }: {
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  children: ReactNode;
}) {
  const [position, setPosition] = useState(CENTER);
  const [handle, setHandle] = useState<HTMLButtonElement | null>(null);
  const drag = useRef<{ start: Position; position: Position } | null>(null);

  useEffect(() => {
    const dialog = handle?.closest<HTMLElement>('[role="dialog"]');
    if (!isOpen || !dialog) return;
    const keepVisible = () => setPosition(current => keepInViewport(current, dialog));
    const observer = new ResizeObserver(keepVisible);
    observer.observe(dialog);
    window.addEventListener('resize', keepVisible);
    const viewport = window.visualViewport;
    viewport?.addEventListener('resize', keepVisible);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', keepVisible);
      viewport?.removeEventListener('resize', keepVisible);
    };
  }, [handle, isOpen]);

  const startDrag = (event: PointerEvent<HTMLElement>) => {
    if (!event.isPrimary || event.button !== 0) return;
    drag.current = { start: { x: event.clientX, y: event.clientY }, position };
    event.currentTarget.setPointerCapture(event.pointerId);
  };

  const moveDrag = (event: PointerEvent<HTMLElement>) => {
    const initial = drag.current;
    const dialog = event.currentTarget.closest<HTMLElement>('[role="dialog"]');
    if (!initial || !dialog || !event.currentTarget.hasPointerCapture(event.pointerId)) return;
    setPosition(keepInViewport({
      x: initial.position.x + event.clientX - initial.start.x,
      y: initial.position.y + event.clientY - initial.start.y,
    }, dialog));
  };

  const moveWithKeyboard = (event: KeyboardEvent<HTMLButtonElement>) => {
    if (event.key === 'Home') {
      event.preventDefault();
      setPosition(CENTER);
      return;
    }
    const step = KEYBOARD_MOVE.get(event.key);
    const dialog = event.currentTarget.closest<HTMLElement>('[role="dialog"]');
    if (!step || !dialog) return;
    event.preventDefault();
    setPosition(current => keepInViewport({ x: current.x + step.x, y: current.y + step.y }, dialog));
  };

  return (
    <Modal
      isOpen={isOpen}
      onOpenChange={open => {
        if (!open) {
          drag.current = null;
          setPosition(CENTER);
        }
        onOpenChange(open);
      }}
      scrollBehavior="inside"
      backdrop="opaque"
      placement="center"
      hideCloseButton
      classNames={{ base: "mx-4 my-4 sm:mx-4 sm:my-4 max-w-[800px] max-h-[calc(100%_-_2rem)]" }}
    >
      <ModalContent style={{ translate: `${position.x}px ${position.y}px` }}>
        {onClose => (
          <>
            <ModalHeader
              className="group/diagnosis-heading touch-none cursor-move select-none items-center justify-between gap-3"
              onPointerDown={startDrag}
              onPointerMove={moveDrag}
              onLostPointerCapture={() => { drag.current = null; }}
            >
              {title}
              <button
                type="button"
                ref={setHandle}
                aria-label="移动诊断结果窗口，使用方向键移动，Home 键居中"
                title="拖动窗口"
                className="flex size-6 shrink-0 cursor-move items-center justify-center rounded text-default-500 [@media(hover:hover)]:opacity-0 group-hover/diagnosis-heading:opacity-100 hover:text-foreground focus-visible:opacity-100 focus-visible:outline focus-visible:outline-primary"
                onKeyDown={moveWithKeyboard}
              >
                <span aria-hidden="true">⠿</span>
              </button>
            </ModalHeader>
            <ModalBody className="min-h-0 min-w-0 py-0">{children}</ModalBody>
            <ModalFooter className="shrink-0">
              <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>关闭</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
