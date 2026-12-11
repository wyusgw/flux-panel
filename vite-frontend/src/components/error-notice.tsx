import { useId, useLayoutEffect, useRef } from 'react';

interface ErrorNoticeProps {
  message: string;
  detail?: string;
  actionLabel: string;
  onAction: () => void;
  dismissible?: boolean;
}

export function ErrorNotice({ message, detail, actionLabel, onAction, dismissible = false }: ErrorNoticeProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const messageId = useId();

  useLayoutEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);

  return (
    <dialog ref={ref} aria-labelledby={titleId} aria-describedby={messageId}
      className="error-notice mx-auto mt-[10dvh] w-[calc(100%-2rem)] max-w-none rounded-lg bg-[#020202] px-4 py-7 text-center text-[#e5e1e6] sm:w-1/2"
      onCancel={event => { event.preventDefault(); if (dismissible) onAction(); }}
      onClick={event => {
        if (!dismissible || event.target !== event.currentTarget) return;
        const bounds = event.currentTarget.getBoundingClientRect();
        if (event.clientX < bounds.left || event.clientX > bounds.right ||
            event.clientY < bounds.top || event.clientY > bounds.bottom) onAction();
      }}>
      <h2 id={titleId} className="text-[28px] font-semibold leading-9">错误</h2>
      <div id={messageId} className="mt-1 space-y-1 whitespace-pre-wrap [overflow-wrap:anywhere] text-sm font-semibold leading-5">
        <p>{message}</p>
        <p>Error: {detail?.trim().replace(/^error\s*[:：]\s*/i, '') || '未提供详细错误信息。'}</p>
      </div>
      <button type="button" className="error-notice-action mt-3 text-sm font-semibold focus:outline-none focus-visible:underline"
        onClick={onAction}>{actionLabel}</button>
    </dialog>
  );
}
