import { ReactNode } from "react";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { Button } from "@heroui/button";

interface ConfirmDialogProps {
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  message: ReactNode;
  confirmText?: string;
  confirmDisabled?: boolean;
  onConfirm: () => void;
  loading?: boolean;
}

export const ConfirmDialog = ({
  isOpen,
  onOpenChange,
  title,
  message,
  confirmText = "确定",
  confirmDisabled,
  onConfirm,
  loading
}: ConfirmDialogProps) => (
  <Modal isOpen={isOpen} onOpenChange={onOpenChange} size="sm" placement="center" backdrop="opaque" scrollBehavior="inside" hideCloseButton
    classNames={{ base: "notice-dialog", body: "notice-body", backdrop: "bg-black/50" }}>
    <ModalContent>
      {(onClose) => (
        <>
          <ModalHeader className="[overflow-wrap:anywhere]">{title}</ModalHeader>
          <ModalBody>
            <div className="space-y-3 break-words text-sm leading-[22px] text-foreground">{message}</div>
          </ModalBody>
          <ModalFooter>
            <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>取消</Button>
            <Button size="sm" color="primary" className="dialog-btn" onPress={onConfirm} isLoading={loading} isDisabled={confirmDisabled}>{confirmText}</Button>
          </ModalFooter>
        </>
      )}
    </ModalContent>
  </Modal>
);
