import { useEffect, useRef, useState } from "react";
import { CheckOutlined, CopyOutlined, RightOutlined } from "@/components/ant-icons";

interface CopyableCommandProps {
  label: string;
  command?: string;
  copyLabel?: string;
  onCopy: (command: string) => Promise<boolean>;
}

const COPY_IDLE_STYLE =
  "text-default-400 hover:text-foreground group-hover/copy:opacity-100 focus-visible:opacity-100 " +
  "[@media(hover:hover)_and_(pointer:fine)]:opacity-0";

export function CopyableCommand({ label, command, copyLabel = "复制命令", onCopy }: CopyableCommandProps) {
  const [copied, setCopied] = useState<{ command: string } | null>(null);
  const copyAttempt = useRef(0);
  const showCheck = copied !== null && copied.command === command;

  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(null), 1500);
    return () => window.clearTimeout(timer);
  }, [copied]);

  const handleCopy = async () => {
    if (!command) return;

    const attempt = ++copyAttempt.current;
    setCopied(null);
    if (await onCopy(command) && attempt === copyAttempt.current) {
      setCopied({ command });
    }
  };

  return (
    <div className="group/copy relative rounded-lg bg-default-100 dark:bg-content2">
      <details className="group/command">
        <summary className="flex min-h-10 cursor-pointer list-none items-center gap-2 rounded-lg py-2 pl-3 pr-12 text-sm text-foreground focus-visible:outline-offset-[-3px] [&::-webkit-details-marker]:hidden">
          <RightOutlined aria-hidden="true" className="size-3 shrink-0 transition-transform group-open/command:rotate-90 motion-reduce:transition-none" />
          {label}
        </summary>
        <code className="block px-3 pb-3 font-mono text-xs whitespace-pre-wrap break-all text-foreground">{command}</code>
      </details>
      <button
        type="button"
        className={`absolute right-1 top-1 grid size-8 place-items-center rounded transition-opacity motion-reduce:transition-none ${showCheck ? "text-success" : COPY_IDLE_STYLE}`}
        aria-label={showCheck ? `${copyLabel}（已复制）` : copyLabel}
        title={showCheck ? "已复制" : copyLabel}
        disabled={!command}
        onClick={handleCopy}
      >
        {showCheck ? <CheckOutlined aria-hidden="true" /> : <CopyOutlined aria-hidden="true" />}
      </button>
    </div>
  );
}
