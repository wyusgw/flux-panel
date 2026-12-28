import { tr } from "../i18n/index.ts";
import { EmptyState } from "@/components/empty-state";
import { HelpTooltip } from "@/components/help-tooltip";
import { Select, SelectItem } from "@/components/select";

export function DirectForwardSelect({ value, onChange }: {
  value: number;
  onChange: (mode: number) => void;
}) {
  return (
    <div className="flex items-center gap-3">
      <span className="whitespace-nowrap text-sm font-semibold text-foreground">
        <HelpTooltip content={tr("保存后自动同步既有规则。禁止：暂停未选出口的规则，选好出口后可恢复。可选：保留规则当前的转发路径。强制：清除原出口并改为入口直出，原本暂停的规则保持暂停。目标不符合入口限制时会暂停。入口离线时等待同步，旧出口上线后自动清理。")}>{tr("直接转发 / 入口直出策略")}</HelpTooltip>
      </span>
      <Select listboxProps={{ emptyContent: <EmptyState compact /> }}
        size="sm"
        aria-label={tr("直接转发 / 入口直出策略")}
        className="flex-1"
        disallowEmptySelection
        selectedKeys={[value.toString()]}
        onSelectionChange={(keys) => {
          const selectedKey = Array.from(keys)[0] as string;
          if (selectedKey) onChange(Number(selectedKey));
        }}
        variant="bordered"
      >
        <SelectItem key="0">{tr("禁止直接转发")}</SelectItem>
        <SelectItem key="1">{tr("可选直接转发")}</SelectItem>
        <SelectItem key="2">{tr("强制直接转发")}</SelectItem>
      </Select>
    </div>
  );
}
