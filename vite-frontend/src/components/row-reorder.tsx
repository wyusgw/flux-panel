import { useCallback, useState, type ReactNode } from 'react';
import {
  DndContext, KeyboardSensor, PointerSensor, closestCenter, pointerWithin,
  useSensor, useSensors, type CollisionDetection,
} from '@dnd-kit/core';
import { SortableContext, sortableKeyboardCoordinates, useSortable } from '@dnd-kit/sortable';

const findRow: CollisionDetection = args =>
  args.pointerCoordinates ? pointerWithin(args) : closestCenter(args);

export function RowReorder({ items, onMove, children, className = "", disabled = false }: {
  items: { id: number }[];
  onMove: (from: number, to: number) => Promise<void>;
  children: ReactNode;
  className?: string;
  disabled?: boolean;
}) {
  const [saving, setSaving] = useState(false);
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 6 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  );

  return (
    <DndContext sensors={sensors} collisionDetection={findRow}
      autoScroll={{ canScroll: el => el.scrollHeight > el.clientHeight }}
      onDragEnd={async ({ active, over }) => {
        if (disabled || saving || !over || active.id === over.id) return;
        setSaving(true);
        try {
          await onMove(Number(active.id), Number(over.id));
        } finally {
          setSaving(false);
        }
      }}
    >
      <SortableContext items={items} disabled={disabled || saving}>
        <div className={`settings-table-scroll ${className}`}>{children}</div>
      </SortableContext>
    </DndContext>
  );
}

export function RowReorderHandle({ id, name }: { id: number; name: string }) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, isDragging, isOver, activeIndex, index } = useSortable({ id });
  // HeroUI 管理表格行；按钮接收手势，整行作为放置目标。
  const attach = useCallback((button: HTMLButtonElement | null) => {
    setActivatorNodeRef(button);
    setNodeRef(button?.closest('tr') ?? null);
  }, [setActivatorNodeRef, setNodeRef]);

  return (
    <button type="button" ref={attach} {...attributes} {...listeners}
      aria-label={`拖动调整顺序：${name}`} title="拖动调整顺序"
      className="row-reorder-handle"
      data-dragging={isDragging || undefined}
      data-drop-edge={isOver && !isDragging ? (index < activeIndex ? 'top' : 'bottom') : undefined}
      onPointerDown={e => { e.stopPropagation(); listeners?.onPointerDown?.(e); }}
      onClick={e => e.stopPropagation()}
    >
      <svg className="w-4 h-4" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
        <circle cx="9" cy="6" r="1.5" /><circle cx="15" cy="6" r="1.5" />
        <circle cx="9" cy="12" r="1.5" /><circle cx="15" cy="12" r="1.5" />
        <circle cx="9" cy="18" r="1.5" /><circle cx="15" cy="18" r="1.5" />
      </svg>
    </button>
  );
}
