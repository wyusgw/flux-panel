import { tr } from "../i18n/index.ts";
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { CheckOutlined, CopyOutlined, RightOutlined } from "@/components/ant-icons";
import { Collapse } from "@/components/collapse";

interface CopyableCommandProps {
  label: string;
  command?: string;
  copyLabel?: string;
  layout?: "inline" | "section";
  leadingContent?: ReactNode;
  onCopy: (command: string) => Promise<boolean>;
}

const COPY_IDLE_STYLE =
  "text-default-400 hover:text-foreground group-hover/copy:opacity-100 focus-visible:opacity-100 " +
  "[@media(hover:hover)_and_(pointer:fine)]:opacity-0";

const TRIGGER_STYLE =
  "flex w-full cursor-pointer items-center gap-2 rounded-md text-left focus-visible:outline-offset-[-3px]";

export function CopyableCommand({
  label,
  command,
  copyLabel = tr("复制命令"),
  layout = "inline",
  leadingContent,
  onCopy,
}: CopyableCommandProps) {
  const [copied, setCopied] = useState<{ command: string } | null>(null);
  const copyAttempt = useRef(0);
  const showCheck = copied !== null && copied.command === command;
  const isSection = layout === "section";
  const [isOpen, setIsOpen] = useState(isSection);
  const panelId = useId();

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
      aria-label={showCheck ? tr("{0}（已复制）", copyLabel) : copyLabel}
      title={showCheck ? tr("已复制") : copyLabel}
      disabled={!command}
      onClick={handleCopy}
    >
      {showCheck ? <CheckOutlined aria-hidden="true" /> : <CopyOutlined aria-hidden="true" />}
    </button>
  );
  const triggerStyle = isSection
    ? "min-h-7 flex-row-reverse justify-between font-medium"
    : "min-h-8 pl-2 pr-8 text-xs text-default-600";
  const codeStyle = isSection ? "px-4 py-4 pr-9 leading-relaxed" : "px-3 py-2";

  return (
    <div className="group/copy min-w-0">
      <div className={leadingContent ? "grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-2" : undefined}>
        {leadingContent}
        <div className="relative min-w-0">
          <button
            type="button"
            className={`${TRIGGER_STYLE} ${triggerStyle}`}
            aria-expanded={isOpen}
            aria-controls={panelId}
            onClick={() => setIsOpen(open => !open)}
          >
            <RightOutlined aria-hidden="true" className="size-3 shrink-0" />
            <span className="min-w-0 wrap-anywhere">{label}</span>
          </button>
          {!isSection && copyButton}
        </div>
      </div>
      <Collapse id={panelId} isOpen={isOpen}>
        <div className="relative mt-1 rounded-lg border border-default-200 bg-default-100 dark:bg-black">
          <code className={`block wrap-anywhere font-mono text-xs whitespace-pre-wrap text-foreground ${codeStyle}`}>{command}</code>
          {isSection && copyButton}
        </div>
      </Collapse>
    </div>
  );
}
