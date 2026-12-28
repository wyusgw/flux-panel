import { tr } from "../i18n/index.ts";
import type { ReactNode } from "react";
import { Button } from "@heroui/button";
import { Modal, ModalBody, ModalContent, ModalFooter, ModalHeader } from "@/components/draggable-modal";

export function DiagnosisResultDialog({ isOpen, onOpenChange, title, children }: {
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  children: ReactNode;
}) {
  return (
    <Modal
      isOpen={isOpen}
      onOpenChange={onOpenChange}
      scrollBehavior="inside"
      backdrop="opaque"
      placement="center"
      hideCloseButton
      classNames={{ base: "mx-4 my-4 sm:mx-4 sm:my-4 max-w-[800px] max-h-[calc(100%_-_2rem)]" }}
    >
      <ModalContent>
        {onClose => (
          <>
            <ModalHeader>{title}</ModalHeader>
            <ModalBody className="min-h-0 min-w-0 py-0">{children}</ModalBody>
            <ModalFooter className="shrink-0">
              <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>{tr("关闭")}</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
