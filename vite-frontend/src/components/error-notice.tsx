import { tr } from "../i18n/index.ts";
import { NoticeHeading, useDialogDrag } from './draggable-modal';
import { Button } from '@heroui/button';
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
    <dialog ref={ref} role="alertdialog" data-react-aria-top-layer="" aria-labelledby={titleId} aria-describedby={messageId}
      className="notice-dialog error-notice m-auto rounded-lg border-0 bg-content1 p-0 text-left text-foreground shadow-small"
      data-blur-background={blurBackground || undefined}
      onCancel={event => { event.preventDefault(); if (dismissible) onAction(); }}
      onClick={event => {
        if (!dismissible || event.target !== event.currentTarget) return;
        const bounds = event.currentTarget.getBoundingClientRect();
        if (event.clientX < bounds.left || event.clientX > bounds.right ||
            event.clientY < bounds.top || event.clientY > bounds.bottom) onAction();
      }}>
      <header {...dragProps} className="flex touch-none cursor-move select-none items-start gap-2.5 focus-visible:underline">
        <NoticeHeading kind="error" id={titleId}>{message}</NoticeHeading>
      </header>
      <p id={messageId} className="notice-body whitespace-pre-wrap">
        {detail?.trim().replace(/^error\s*[:：]\s*/i, '') || tr("未提供详细错误信息。")}
      </p>
      <footer>
        <Button size="sm" color="primary" onPress={onAction}>{actionLabel}</Button>
      </footer>
    </dialog>,
    document.body
  );
}

interface InlineErrorProps {
  message: string;
  onRetry?: () => void;
  retryLabel?: string;
}

export function InlineError({ message, onRetry, retryLabel = tr("重试") }: InlineErrorProps) {
  return (
    <div className="flex flex-wrap items-center justify-center gap-x-3 gap-y-2 text-sm text-foreground">
      <div role="alert" className="flex min-w-0 items-start gap-2 text-left leading-[22px]">
        <span className="mt-[3px] shrink-0"><ToastErrorIcon compact /></span>
        <span className="min-w-0 whitespace-pre-wrap [overflow-wrap:anywhere]">{message}</span>
      </div>
      {onRetry && <Button size="sm" variant="bordered" className="dialog-btn" onPress={onRetry}>{retryLabel}</Button>}
    </div>
  );
}
