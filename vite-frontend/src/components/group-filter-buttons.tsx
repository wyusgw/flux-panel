import { Button } from "@heroui/button";
import { tr } from "../i18n/index.ts";
import { groupLabel, type GroupLabelSource } from "@/utils/group-label";

interface GroupFilterButtonsProps<T extends GroupLabelSource> {
  groups: T[];
  count: (group: T) => number;
  ungrouped: { id: number; count: number | '—' } | null;
  value: number | null;
  onChange: (id: number | null) => void;
}

export function GroupFilterButtons<T extends GroupLabelSource>({
  groups, count, ungrouped, value, onChange,
}: GroupFilterButtonsProps<T>) {
  const options = [
    { id: null, label: tr("全部") },
    ...(ungrouped ? [{ id: ungrouped.id, label: `${tr("未分组")} (${ungrouped.count})` }] : []),
    ...groups.map(group => ({ id: group.id, label: `${groupLabel(group)} (${count(group)})` })),
  ];

  return options.map(({ id, label }) => {
    const selected = value === id;
    return (
      <Button
        key={id ?? 'all'}
        size="sm"
        variant={selected ? 'solid' : 'light'}
        color={selected ? 'primary' : 'default'}
        aria-pressed={selected}
        className={`h-[22px] min-w-max rounded px-2 outline-0! focus-visible:underline
          ${id === null ? '-ml-0.5' : '-ml-2.5'}
          ${selected ? 'data-[hover=true]:opacity-100!' : 'data-[hover=true]:bg-transparent hover:text-primary'}`}
        onPress={() => onChange(id)}
      >
        {label}
      </Button>
    );
  });
}
