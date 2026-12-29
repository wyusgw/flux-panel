import { useId, type ReactNode } from "react";
import { RightOutlined } from "./ant-icons";
import { HelpTooltip } from "./help-tooltip";
import { Collapse } from "./collapse";

interface SettingsDisclosureProps {
  title: string;
  help?: string;
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  children: ReactNode;
}

export function SettingsDisclosure({ title, help, isOpen, onOpenChange, children }: SettingsDisclosureProps) {
  const panelId = useId();

  const trigger = (
    <button
      type="button"
      aria-expanded={isOpen}
      aria-controls={panelId}
      onClick={() => onOpenChange(!isOpen)}
      className="settings-disclosure-trigger flex cursor-pointer items-center gap-2.5 text-left leading-5 outline-none before:absolute before:inset-0 focus-visible:underline"
    >
      <RightOutlined className={`size-3.5 shrink-0 transition-transform duration-300 motion-reduce:transition-none ${isOpen ? "rotate-90" : ""}`} />
      {title}
    </button>
  );

  return (
    <div className="rounded-lg border border-default-200 dark:border-[#424242]">
      <div className={`relative flex min-h-[46px] items-center rounded-t-[7px] bg-default-100 px-4 py-3 text-sm font-medium text-foreground dark:bg-[#2b2b2b] [&_.help-trigger]:relative ${isOpen ? "" : "rounded-b-[7px]"}`}>
        {help ? <HelpTooltip content={help}>{trigger}</HelpTooltip> : trigger}
      </div>
      <Collapse
        id={panelId}
        isOpen={isOpen}
        contentClassName="space-y-3.5 rounded-b-[7px] border-t border-default-200 bg-content1 p-3 sm:p-4 dark:border-[#424242] dark:bg-[#141414]"
      >
        {children}
      </Collapse>
    </div>
  );
}
