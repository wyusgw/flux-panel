import { tr } from "../i18n/index.ts";
import { Select, SelectItem } from "@/components/select";

export const resetDayOptions = Array.from({ length: 31 }, (_, i) => ({
  label: tr("每月 {0} 日", i + 1),
  value: String(i + 1),
}));

export function ResetTimeSelect({ label, value, onChange, isChanged = false }: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  isChanged?: boolean;
}) {
  const [hour, minute] = value.split(':');
  return (
    <div className="flex items-center gap-1">
      {[tr("时"), tr("分")].map((unit) => {
        const isHour = unit === tr("时");
        return (
          <Select
            key={unit}
            aria-label={tr("{0}（{1}）", label, unit)}
            selectedKeys={[isHour ? hour : minute]}
            disallowEmptySelection
            isVirtualized={false}
            onSelectionChange={(keys) => {
              const value = Array.from(keys)[0];
              if (typeof value === 'string') {
                onChange(isHour ? `${value}:${minute}` : `${hour}:${value}`);
              }
            }}
            size="sm"
            variant="bordered"
            className="min-w-0 flex-1"
            classNames={{ trigger: isChanged ? 'border-warning-300 data-[hover=true]:border-warning-400' : '' }}
          >
            {Array.from({ length: isHour ? 24 : 60 }, (_, i) => {
              const value = String(i).padStart(2, '0');
              return <SelectItem key={value}>{value + ' ' + unit}</SelectItem>;
            })}
          </Select>
        );
      })}
    </div>
  );
}
