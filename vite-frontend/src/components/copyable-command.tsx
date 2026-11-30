import { CopyOutlined } from "@/components/ant-icons";

interface CopyableCommandProps {
  command?: string;
  copyLabel?: string;
  onCopy: (command: string) => void;
}

export function CopyableCommand({ command, copyLabel = "复制命令", onCopy }: CopyableCommandProps) {
  return (
    <div className="relative rounded-lg bg-default-100 p-3 pr-10 dark:bg-content2">
      <code className="block font-mono text-xs whitespace-pre-wrap break-all text-foreground">{command}</code>
      <button
        type="button"
        className="absolute right-2 top-2 text-default-400 hover:text-foreground"
        aria-label={copyLabel}
        title={copyLabel}
        disabled={!command}
        onClick={() => command && onCopy(command)}
      >
        <CopyOutlined aria-hidden="true" />
      </button>
    </div>
  );
}
