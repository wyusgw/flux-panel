import { Button } from "@heroui/button";
import { Modal, ModalBody, ModalContent, ModalFooter, ModalHeader } from "@/components/draggable-modal";
import { InfoCircleFilled } from "@/components/ant-icons";
import { CopyableCommand } from "@/components/copyable-command";
import { OfflineDeploymentDownloads, type OfflineDownloadUrls } from "@/components/offline-deployment-downloads";

interface OfflineDeploymentDialogProps {
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  info?: { offlineCommand: string; downloadUrls: OfflineDownloadUrls } | null;
  onCopy: (command: string, successMessage: string) => Promise<boolean>;
}

export function OfflineDeploymentDialog({ isOpen, onOpenChange, title, info, onCopy }: OfflineDeploymentDialogProps) {
  return (
    <Modal
      isOpen={isOpen}
      onOpenChange={onOpenChange}
      size="sm"
      placement="center"
      backdrop="opaque"
      scrollBehavior="inside"
      hideCloseButton
      classNames={{ base: "offline-deployment-dialog mx-4 my-4 max-h-[calc(100dvh-2rem)] max-w-[416px] sm:mx-4 sm:my-4" }}
    >
      <ModalContent>
        {(onClose) => (
          <>
            <ModalHeader className="items-center gap-3 px-5 pt-5 pb-4 sm:px-6">
              <InfoCircleFilled aria-hidden="true" className="size-5 shrink-0 text-primary" />
              <h2 className="text-base font-semibold">离线部署</h2>
            </ModalHeader>
            <ModalBody className="min-h-0 gap-3 px-5 py-0 text-sm min-[448px]:pl-[52px] sm:pr-6 sm:pl-14">
              <div className="border-y border-default-200 py-2">
                <OfflineDeploymentDownloads urls={info?.downloadUrls} onCopy={onCopy} />
              </div>
              <CopyableCommand
                label={`${title} 的离线对接命令`}
                command={info?.offlineCommand}
                layout="section"
                onCopy={command => onCopy(command, "已复制离线对接命令")}
              />
              <div className="space-y-2 leading-relaxed text-default-600">
                <p><strong className="font-medium text-foreground">使用方法</strong>　将离线包上传到目标机器并命名为 <code className="text-foreground">offline.zip</code>，将下载的 <code className="text-foreground">offline.sh</code> 放在同一目录，然后运行对接命令。</p>
                <p><strong className="font-medium text-foreground">提示</strong>　目标机器需安装 <code className="text-foreground">unzip</code>。</p>
              </div>
            </ModalBody>
            <ModalFooter className="px-5 pt-5 pb-4 sm:px-6">
              <Button size="sm" color="primary" onPress={onClose}>知道了</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
