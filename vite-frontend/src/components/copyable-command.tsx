import { CopyOutlined, RightOutlined } from "@/components/ant-icons";

interface CopyableCommandProps {
  label: string;
  command?: string;
  copyLabel?: string;
  onCopy: (command: string) => void;
}

export function CopyableCommand({ label, command, copyLabel = "复制命令", onCopy }: CopyableCommandProps) {
  return (
    <div className="relative rounded-lg bg-default-100 dark:bg-content2">
      <details className="group/command">
        <summary className="flex min-h-10 cursor-pointer list-none items-center gap-2 rounded-lg py-2 pl-3 pr-12 text-sm text-foreground focus-visible:outline-offset-[-3px] [&::-webkit-details-marker]:hidden">
          <RightOutlined aria-hidden="true" className="size-3 shrink-0 transition-transform group-open/command:rotate-90 motion-reduce:transition-none" />
          {label}
        </summary>
        <code className="block px-3 pb-3 font-mono text-xs whitespace-pre-wrap break-all text-foreground">{command}</code>
      </details>
      <button
        type="button"
        className="absolute right-1 top-1 grid size-8 place-items-center rounded text-default-400 hover:text-foreground"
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
