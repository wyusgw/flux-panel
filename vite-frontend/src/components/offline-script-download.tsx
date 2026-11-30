import { Button } from "@heroui/button";
import { DownloadOutlined } from "@/components/ant-icons";

const DEFAULT_OFFLINE_SCRIPT_URL = "https://github.com/wyusgw/flux-panel/releases/latest/download/offline.sh";

export function OfflineScriptDownload({ url }: { url?: string }) {
  return (
    <Button
      as="a"
      href={url || DEFAULT_OFFLINE_SCRIPT_URL}
      download="offline.sh"
      target="_blank"
      rel="noopener noreferrer"
      size="sm"
      variant="bordered"
      startContent={<DownloadOutlined aria-hidden="true" />}
    >
      下载 offline.sh
    </Button>
  );
}
