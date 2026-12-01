import { CopyableCommand } from "@/components/copyable-command";

export interface OfflineDownloadUrls {
  offlineAmd64: string;
  offlineArm64: string;
  offlineScript?: string;
}

const DEFAULT_OFFLINE_SCRIPT_URL = "https://github.com/wyusgw/flux-panel/releases/latest/download/offline.sh";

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
      <p className="font-medium text-foreground">请按目标机器的架构下载离线包。</p>
      <ul className="space-y-0.5">
        {downloads.map(({ urlKey, filename, architecture }) => {
          const url = urls?.[urlKey] || (urlKey === "offlineScript" ? DEFAULT_OFFLINE_SCRIPT_URL : undefined);
          if (!url) return null;

          const destination = architecture ? "offline.zip" : filename;
          const command = `curl -fL -o ${destination} -- '${url.replace(/'/g, "'\\''")}'`;
          const copyTarget = architecture ?? filename;
          return (
            <li key={filename} className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-2 gap-y-1">
              <a
                className="col-start-1 row-start-1 min-w-0 justify-self-start rounded-sm wrap-anywhere text-primary outline-offset-2 transition-colors hover:text-primary-700 focus-visible:outline-2 focus-visible:outline-primary motion-reduce:transition-none dark:hover:text-primary/70"
                href={url}
                download={destination}
                target="_blank"
                rel="noopener noreferrer"
              >
                {filename}
              </a>
              <CopyableCommand
                label="下载命令"
                className="col-start-2 row-start-1 has-[details[open]]:col-[1/-1] has-[details[open]]:row-start-2"
                command={command}
                copyLabel={`复制 ${copyTarget} 下载命令`}
                onCopy={text => onCopy(text, `已复制 ${copyTarget} 下载命令`)}
              />
            </li>
          );
        })}
      </ul>
    </div>
  );
}
