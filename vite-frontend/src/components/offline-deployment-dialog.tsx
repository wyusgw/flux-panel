import { tr } from "../i18n/index.ts";
import { Button } from "@heroui/button";
import { Modal, ModalBody, ModalContent, ModalFooter, NoticeHeader } from "@/components/draggable-modal";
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
      classNames={{ base: "offline-deployment-dialog notice-dialog my-4 max-h-[calc(100dvh-2rem)] sm:my-4", body: "notice-body" }}
    >
      <ModalContent>
        {(onClose) => (
          <>
            <NoticeHeader>{tr("离线部署")}</NoticeHeader>
            <ModalBody className="min-h-0 gap-3">
              <div className="border-y border-default-200 py-2">
                <OfflineDeploymentDownloads urls={info?.downloadUrls} onCopy={onCopy} />
              </div>
              <CopyableCommand
                label={tr("{0} 的离线对接命令", title)}
                command={info?.offlineCommand}
                layout="section"
                onCopy={command => onCopy(command, tr("已复制离线对接命令"))}
              />
              <div className="space-y-2 leading-relaxed text-default-600">
                <p><strong className="font-medium text-foreground">{tr("使用方法")}</strong>　{tr("将离线包上传到目标机器并命名为")} <code className="text-foreground">offline.zip</code>{tr("，将下载的")} <code className="text-foreground">offline.sh</code> {tr("放在同一目录，然后运行对接命令。")}</p>
                <p><strong className="font-medium text-foreground">{tr("提示")}</strong>　{tr("目标机器需安装")} <code className="text-foreground">unzip</code>。</p>
              </div>
            </ModalBody>
            <ModalFooter>
              <Button size="sm" color="primary" onPress={onClose}>{tr("知道了")}</Button>
            </ModalFooter>
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
