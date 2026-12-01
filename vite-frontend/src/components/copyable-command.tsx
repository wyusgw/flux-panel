import { useEffect, useRef, useState } from "react";
import { CheckOutlined, CopyOutlined, RightOutlined } from "@/components/ant-icons";

interface CopyableCommandProps {
  label: string;
  command?: string;
  copyLabel?: string;
  className?: string;
  layout?: "inline" | "section";
  onCopy: (command: string) => Promise<boolean>;
}

const COPY_IDLE_STYLE =
  "text-default-400 hover:text-foreground group-hover/copy:opacity-100 focus-visible:opacity-100 " +
  "[@media(hover:hover)_and_(pointer:fine)]:opacity-0";

const SUMMARY_STYLE =
  "flex cursor-pointer list-none items-center gap-2 rounded-md focus-visible:outline-offset-[-3px] [&::-webkit-details-marker]:hidden";

export function CopyableCommand({
  label,
  command,
  copyLabel = "复制命令",
  className = "",
  layout = "inline",
  onCopy,
}: CopyableCommandProps) {
  const [copied, setCopied] = useState<{ command: string } | null>(null);
  const copyAttempt = useRef(0);
  const showCheck = copied !== null && copied.command === command;
  const isSection = layout === "section";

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

  const copyButton = (
    <button
      type="button"
      className={`absolute right-0 top-0 grid size-8 place-items-center rounded transition-opacity motion-reduce:transition-none ${showCheck ? "text-success" : COPY_IDLE_STYLE}`}
      aria-label={showCheck ? `${copyLabel}（已复制）` : copyLabel}
      title={showCheck ? "已复制" : copyLabel}
      disabled={!command}
      onClick={handleCopy}
    >
      {showCheck ? <CheckOutlined aria-hidden="true" /> : <CopyOutlined aria-hidden="true" />}
    </button>
  );
  const summaryStyle = isSection
    ? "min-h-7 flex-row-reverse justify-between font-medium"
    : "min-h-8 pl-2 pr-8 text-xs text-default-600 hover:bg-default-100";
  const codeStyle = isSection ? "px-4 py-4 pr-9 leading-relaxed" : "px-3 py-2";

  return (
    <div className={`group/copy relative min-w-0 ${className}`}>
      <details className="group/command" open={isSection}>
        <summary className={`${SUMMARY_STYLE} ${summaryStyle}`}>
          <RightOutlined aria-hidden="true" className="size-3 shrink-0 transition-transform group-open/command:rotate-90 motion-reduce:transition-none" />
          <span className="min-w-0 wrap-anywhere">{label}</span>
        </summary>
        <div className="relative mt-1 rounded-lg border border-default-200 bg-default-100 dark:bg-black">
          <code className={`block wrap-anywhere font-mono text-xs whitespace-pre-wrap text-foreground ${codeStyle}`}>{command}</code>
          {isSection && copyButton}
        </div>
      </details>
      {!isSection && copyButton}
    </div>
  );
}
