import { tr } from "../i18n/index.ts";
import { useSyncExternalStore } from 'react';
import toast from 'react-hot-toast';
import { Modal, ModalContent, NoticeHeader, ModalBody, ModalFooter } from '@/components/draggable-modal';
import { Button } from '@heroui/button';
import { ErrorNotice } from '@/components/error-notice';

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

type ApiError = { code?: number; msg?: string };

// 其他 403 可能表示登录失效、页面不可见或未分配套餐，保留各自的提示。
export function isEditForbidden(res?: ApiError | null) {
  return res?.code === 403 && res.msg?.trim() === '禁止编辑';
}

export function showEditForbidden(summary?: string) {
  const title = tr("操作失败") + "(403)";
  const message = [tr("禁止编辑"), summary].filter(Boolean).join('\n');
  if (queue.some(item => item.title === title && item.message === message)) return;
  showErrorDialog({ title, message });
}

/** 通常用短提示显示的接口错误，禁止编辑时改用统一弹窗。 */
export function showApiErrorToast(res: ApiError, fallback: string) {
  if (isEditForbidden(res)) return showEditForbidden();
  toast.error(res.msg ? tr(res.msg) : fallback);
}

/**
 * 接口返回失败时的统一提示：标题为「<操作>失败(<状态码>)」，状态码取接口返回的 code
 * （如参数校验失败 400、未授权 401；业务失败与本地网络错误为 -1），副标题显示服务端给出的原因
 */
export const showApiFailure = (action: string, res?: ApiError | null) => {
  if (isEditForbidden(res)) return showEditForbidden();
  const code = typeof res?.code === 'number' ? `(${res.code})` : '';
  showErrorDialog({ title: tr("{0}失败{1}", action, code), message: tr(res?.msg?.trim() || "未知错误，请稍后重试") });
};

export function ErrorDialogHost() {
  const items = useSyncExternalStore(subscribe, getSnapshot);
  const current = items[0];
  const close = () => { queue = queue.slice(1); emit(); };

  if (current && current.type !== 'info') {
    return <ErrorNotice message={current.title} detail={current.message}
      actionLabel={tr("知道了")} onAction={close} dismissible />;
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
            <NoticeHeader>{current?.title}</NoticeHeader>
            <ModalBody>
              {current?.message && <p className="break-words whitespace-pre-wrap">{current.message}</p>}
            </ModalBody>
            <ModalFooter>
              <Button size="sm" color="primary" onPress={close}>{tr("知道了")}</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
