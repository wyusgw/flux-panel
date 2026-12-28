import { tr } from "../i18n/index.ts";
import { CopyableCommand } from "@/components/copyable-command";

export interface OfflineDownloadUrls {
  offlineAmd64: string;
  offlineArm64: string;
  offlineScript?: string;
}

const DEFAULT_OFFLINE_SCRIPT_URL = "https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/scripts/offline.sh";

const downloads = [
  { urlKey: "offlineAmd64", filename: "flux-panel-offline-amd64.zip", architecture: "x86_64" },
  { urlKey: "offlineArm64", filename: "flux-panel-offline-arm64.zip", architecture: "aarch64" },
  { urlKey: "offlineScript", filename: "offline.sh", architecture: null },
] as const;

interface OfflineDeploymentDownloadsProps {
  urls?: OfflineDownloadUrls;
  onCopy: (command: string, successMessage: string) => Promise<boolean>;
}

export function OfflineDeploymentDownloads({ urls, onCopy }: OfflineDeploymentDownloadsProps) {
  return (
    <div className="space-y-1">
      <p className="font-medium text-foreground">{tr("请下载对应架构的离线包和 offline.sh。")}</p>
      <ul className="space-y-0.5">
        {downloads.map(({ urlKey, filename, architecture }) => {
          const url = urls?.[urlKey] || (urlKey === "offlineScript" ? DEFAULT_OFFLINE_SCRIPT_URL : undefined);
          if (!url) return null;

          const destination = architecture ? "offline.zip" : filename;
          const command = `curl -fL -o ${destination} -- '${url.replace(/'/g, "'\\''")}'`;
          const copyTarget = architecture ?? filename;
          return (
            <li key={filename}>
              <CopyableCommand
                label={tr("下载命令")}
                leadingContent={
                  <a
                    className="min-w-0 justify-self-start rounded-sm wrap-anywhere text-primary outline-offset-2 transition-colors hover:text-primary-700 focus-visible:outline-2 focus-visible:outline-primary motion-reduce:transition-none dark:hover:text-primary/70"
                    href={url}
                    download={destination}
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    {filename}
                  </a>
                }
                command={command}
                copyLabel={tr("复制 {0} 下载命令", copyTarget)}
                onCopy={text => onCopy(text, tr("已复制 {0} 下载命令", copyTarget))}
              />
            </li>
          );
        })}
      </ul>
    </div>
  );
}
