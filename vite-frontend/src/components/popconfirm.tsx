import { tr } from "../i18n/index.ts";
import type { ReactElement, ReactNode } from "react";
import { Button } from "@heroui/button";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/popover";
import { ExclamationCircleFilled } from "@/components/ant-icons";

interface PopconfirmProps {
  trigger: ReactElement;
  title: string;
  children?: ReactNode;
  placement?: "top" | "bottom";
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  onConfirm: () => void;
  confirmText?: string;
  loading?: boolean;
  portalContainer?: HTMLElement;
}

export function Popconfirm({ trigger, title, children, placement = "top", isOpen, onOpenChange, onConfirm, confirmText = tr("确定"), loading = false, portalContainer }: PopconfirmProps) {
  return (
    <Popover portalContainer={portalContainer} placement={placement} showArrow offset={9} radius="sm" isOpen={isOpen}
      classNames={{ base: "dark:before:bg-[#202020]", content: "dark:bg-[#202020]" }}
      onOpenChange={open => { if (!loading) onOpenChange(open); }} dialogProps={{ "aria-label": title }}>
      <PopoverTrigger>{trigger}</PopoverTrigger>
      <PopoverContent className="w-max max-w-[min(346px,calc(100vw-2rem))] items-stretch gap-2 rounded-lg p-3 text-sm leading-[22px]">
        <h4 className="flex items-center gap-2 text-sm font-semibold">
          <ExclamationCircleFilled className="size-3.5 shrink-0 text-[#d89614]" />{title}
        </h4>
        {children && <div className="ms-[22px] max-h-[40vh] space-y-3.5 overflow-y-auto pt-1.5 [overflow-wrap:anywhere]">{children}</div>}
        <div className="flex justify-end gap-2">
          <Button size="sm" radius="sm" variant="bordered" className="h-6 min-w-0 rounded border border-default-300 bg-background px-2 text-sm" isDisabled={loading} onPress={() => onOpenChange(false)}><span className="tracking-[0.15em]">{tr("取消")}</span></Button>
          <Button size="sm" radius="sm" className="h-6 min-w-0 rounded bg-[#1677ff] px-2 text-sm text-white dark:bg-[#1668dc]" isLoading={loading} onPress={onConfirm}><span className={confirmText.length === 2 ? "tracking-[0.15em]" : undefined}>{confirmText}</span></Button>
        </div>
      </PopoverContent>
    </Popover>
  );
}
