import { CopyableCommand } from "@/components/copyable-command";
import { OfflineScriptDownload } from "@/components/offline-script-download";

export interface OfflineDownloadUrls {
  offlineAmd64: string;
  offlineArm64: string;
  offlineScript?: string;
}

const downloads = [
  { urlKey: "offlineAmd64", filename: "flux-panel-offline-amd64.zip", architecture: "x86_64" },
  { urlKey: "offlineArm64", filename: "flux-panel-offline-arm64.zip", architecture: "aarch64" },
] as const;

interface OfflineDeploymentDownloadsProps {
  urls?: OfflineDownloadUrls;
  onCopy: (command: string, successMessage: string) => void;
}

export function OfflineDeploymentDownloads({ urls, onCopy }: OfflineDeploymentDownloadsProps) {
  return (
    <div className="space-y-2">
      <p className="text-default-600">请按目标机器的架构下载离线包。</p>
      <ul className="space-y-2">
        {downloads.map(({ urlKey, filename, architecture }) => {
          const url = urls?.[urlKey];
          if (!url) return null;

          const command = `curl -fL -o ${filename} -- '${url.replace(/'/g, "'\\''")}'`;
          return (
            <li key={filename} className="space-y-1">
              <a className="text-primary underline break-all" href={url} download={filename} target="_blank" rel="noopener noreferrer">
                {filename}（{architecture}）
              </a>
              <CopyableCommand
                label="下载命令"
                command={command}
                copyLabel={`复制 ${architecture} 下载命令`}
                onCopy={text => onCopy(text, `已复制 ${architecture} 下载命令`)}
              />
            </li>
          );
        })}
      </ul>
      <OfflineScriptDownload url={urls?.offlineScript} />
    </div>
  );
}
