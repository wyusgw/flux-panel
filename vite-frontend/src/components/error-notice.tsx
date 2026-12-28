import { tr } from "../i18n/index.ts";
import { useDialogDrag } from './draggable-modal';
import { ToastErrorIcon } from './toast-icons';
import { useId, useLayoutEffect, useRef } from 'react';
import { createPortal } from 'react-dom';

interface ErrorNoticeProps {
  message: string;
  detail?: string;
  actionLabel: string;
  onAction: () => void;
  dismissible?: boolean;
  blurBackground?: boolean;
}

export function ErrorNotice({ message, detail, actionLabel, onAction, dismissible = false, blurBackground = false }: ErrorNoticeProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const dragProps = useDialogDrag();
  const titleId = useId();
  const messageId = useId();

  useLayoutEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    dialog.querySelector('button')?.focus({ preventScroll: true });
    return () => dialog.close();
  }, []);

  // 避开底层表单的 aria-hidden 区域，让 React Aria 忽略提示框内的外部点击判定。
  return createPortal(
    <dialog ref={ref} data-react-aria-top-layer="" aria-labelledby={titleId} aria-describedby={messageId}
      className={`notice-dialog error-notice m-auto rounded-lg border-0 p-0 text-left ${blurBackground ? 'error-blur text-foreground' : 'bg-[#212121] text-[#e5e5e5] shadow-xl'}`}
      onCancel={event => { event.preventDefault(); if (dismissible) onAction(); }}
      onClick={event => {
        if (!dismissible || event.target !== event.currentTarget) return;
        const bounds = event.currentTarget.getBoundingClientRect();
        if (event.clientX < bounds.left || event.clientX > bounds.right ||
            event.clientY < bounds.top || event.clientY > bounds.bottom) onAction();
      }}>
      <header {...dragProps} className="flex touch-none cursor-move select-none items-start gap-2.5 focus-visible:underline">
        <ToastErrorIcon />
        <h2 id={titleId} className="min-w-0 font-semibold">{message}</h2>
      </header>
      <p id={messageId} className="notice-body whitespace-pre-wrap">
        {detail?.trim().replace(/^error\s*[:：]\s*/i, '') || tr("未提供详细错误信息。")}
      </p>
      <footer>
        <button type="button"
          className="error-notice-action rounded-md bg-[#1668dc] font-medium text-white hover:bg-[#2879e8] active:bg-[#1258b8] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
          onClick={onAction}>{actionLabel}</button>
      </footer>
    </dialog>,
    document.body
  );
}
