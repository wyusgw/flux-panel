import { useSyncExternalStore } from 'react';
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from '@/components/draggable-modal';
import { Button } from '@heroui/button';
import { ErrorNotice } from '@/components/error-notice';
import { ToastInfoIcon } from '@/components/toast-icons';

/**
 * 操作失败提示框显示操作标题、服务端原因与确认按钮。
 * 与一闪而过的 toast 不同，它会停留到用户确认，适合需要看清失败原因的场景（如保存规则时名称为空）。
 *
 * 用法：任意位置调用 showErrorDialog({ title, message })，对话框由 Provider 里挂载的 ErrorDialogHost 统一渲染；
 * 同时触发多个时按顺序逐个显示。
 */
export interface ErrorDialogOptions {
  title: string;
  message?: string;
  /** info 用于一般提示，默认显示错误面板 */
  type?: 'error' | 'info';
}

let queue: ErrorDialogOptions[] = [];
const listeners = new Set<() => void>();
const emit = () => listeners.forEach(listener => listener());
const subscribe = (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; };
const getSnapshot = () => queue;

export const showErrorDialog = (options: ErrorDialogOptions) => {
  queue = [...queue, options];
  emit();
};

/** 和失败提示框同样的样式，但图标是蓝色的，用于不算错误的提示（如本站未启用某功能） */
export const showInfoDialog = (options: Omit<ErrorDialogOptions, 'type'>) => {
  showErrorDialog({ ...options, type: 'info' });
};

/**
 * 接口返回失败时的统一提示：标题为「<操作>失败(<状态码>)」，状态码取接口返回的 code
 * （如参数校验失败 400、未授权 401；业务失败与本地网络错误为 -1），副标题显示服务端给出的原因
 */
export const showApiFailure = (action: string, res?: { code?: number; msg?: string } | null) => {
  const code = typeof res?.code === 'number' ? `(${res.code})` : '';
  showErrorDialog({ title: `${action}失败${code}`, message: res?.msg?.trim() || '未知错误，请稍后重试' });
};

export function ErrorDialogHost() {
  const items = useSyncExternalStore(subscribe, getSnapshot);
  const current = items[0];
  const close = () => { queue = queue.slice(1); emit(); };

  if (current && current.type !== 'info') {
    return <ErrorNotice message={current.title} detail={current.message}
      actionLabel="知道了" onAction={close} dismissible />;
  }

  return (
    <Modal
      isOpen={current?.type === 'info'}
      onOpenChange={(open) => { if (!open) close(); }}
      classNames={{ base: 'notice-dialog', body: 'notice-body' }}
      scrollBehavior="inside"
      backdrop="opaque"
      placement="center"
      hideCloseButton
    >
      <ModalContent>
        {() => (
          <>
            <ModalHeader className="flex items-center gap-2.5">
              {/* 全局样式 .toast-icon 把图标固定为 16px（且不在样式层内），这里用 ! 强制设为 24px（对照参考截图：图标约比标题文字略大） */}
              <span className="inline-flex w-6 h-6 flex-shrink-0 [&_svg]:!w-6 [&_svg]:!h-6"><ToastInfoIcon /></span>
              <h2 className="font-semibold break-words min-w-0">{current?.title}</h2>
            </ModalHeader>
            <ModalBody>
              {current?.message && <p className="text-default-600 break-words whitespace-pre-wrap pl-[34px]">{current.message}</p>}
            </ModalBody>
            <ModalFooter>
              <Button size="sm" color="primary" onPress={close}>知道了</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
