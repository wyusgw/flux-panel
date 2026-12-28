import { tr } from "../i18n/index.ts";
import { useCallback, useState, type ReactNode } from 'react';
import {
  DndContext, KeyboardSensor, PointerSensor, closestCenter, pointerWithin,
  useSensor, useSensors, type CollisionDetection, type UniqueIdentifier,
} from '@dnd-kit/core';
import { SortableContext, sortableKeyboardCoordinates, useSortable } from '@dnd-kit/sortable';

const findRow: CollisionDetection = args =>
  args.pointerCoordinates ? pointerWithin(args) : closestCenter(args);

export function RowReorder<Id extends UniqueIdentifier>({ items, onMove, children, className = "", disabled = false }: {
  items: { id: Id }[];
  onMove: (from: Id, to: Id) => void | Promise<void>;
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
        const from = items.find(item => item.id === active.id);
        const to = items.find(item => item.id === over.id);
        if (!from || !to) return;
        setSaving(true);
        try {
          await onMove(from.id, to.id);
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

export function DragGripIcon() {
  return (
    <svg className="size-4" viewBox="3 3 18 18" fill="currentColor" aria-hidden="true">
      <circle cx="9" cy="6" r="1.5" /><circle cx="15" cy="6" r="1.5" />
      <circle cx="9" cy="12" r="1.5" /><circle cx="15" cy="12" r="1.5" />
      <circle cx="9" cy="18" r="1.5" /><circle cx="15" cy="18" r="1.5" />
    </svg>
  );
}

export function RowReorderHandle({ id, name }: { id: UniqueIdentifier; name: string }) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, isDragging, isOver, activeIndex, index } = useSortable({ id });
  // HeroUI 管理表格行；按钮接收手势，整行作为放置目标。
  const attach = useCallback((button: HTMLButtonElement | null) => {
    setActivatorNodeRef(button);
    setNodeRef(button?.closest('tr') ?? null);
  }, [setActivatorNodeRef, setNodeRef]);

  return (
    <button type="button" ref={attach} {...attributes} {...listeners}
      aria-label={tr("拖动调整顺序：{0}", name)} title={tr("拖动调整顺序")}
      className="row-reorder-handle"
      data-dragging={isDragging || undefined}
      data-drop-edge={isOver && !isDragging ? (index < activeIndex ? 'top' : 'bottom') : undefined}
      onPointerDown={e => { e.stopPropagation(); listeners?.onPointerDown?.(e); }}
      onClick={e => e.stopPropagation()}
    >
      <DragGripIcon />
    </button>
  );
}
