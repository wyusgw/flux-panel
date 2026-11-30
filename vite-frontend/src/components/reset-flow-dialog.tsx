import type { ReactNode } from "react";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { formatFlow } from "@/utils/format-flow";

export function ResetFlowDialog({ title, usage, children, isOpen, onClose, onConfirm, loading }: {
  title: string;
  usage: { inFlow?: number; outFlow?: number } | number | null;
  children: ReactNode;
  isOpen: boolean;
  onClose: () => void;
  onConfirm: () => void;
  loading: boolean;
}) {
  const counters: [string, number][] = [];
  if (typeof usage === 'number') {
    counters.push(['总计', usage]);
  } else {
    const inbound = usage?.inFlow ?? 0;
    const outbound = usage?.outFlow ?? 0;
    counters.push(['上行', inbound], ['下行', outbound], ['总计', inbound + outbound]);
  }

  return (
    <ConfirmDialog
      isOpen={isOpen}
      onOpenChange={open => { if (!open) onClose(); }}
      title={title}
      confirmText="重置"
      confirmColor="danger"
      loading={loading}
      onConfirm={onConfirm}
      message={
        <>
          <p className="break-words">{children}</p>
          <dl aria-label="当前已用流量" className={`grid gap-2 rounded-lg border border-default-200 px-3 py-2.5 ${counters.length === 1 ? "grid-cols-1" : "grid-cols-3"}`}>
            {counters.map(([label, bytes]) => (
              <div key={label} className="min-w-0">
                <dt className="text-xs text-default-500">{label}</dt>
                <dd className="mt-1 text-sm font-medium tabular-nums">{usage !== null ? formatFlow(bytes) : '—'}</dd>
              </div>
            ))}
          </dl>
          <p className="text-sm text-default-600">以上统计将归零，此操作不可撤销。</p>
        </>
      }
    />
  );
}
