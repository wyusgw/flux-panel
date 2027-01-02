import { tr } from "../i18n/index.ts";
import { useRef } from "react";
import clsx from "clsx";
import { Input, type InputProps } from "@heroui/input";
import { DownOutlined, UpOutlined } from "@/components/ant-icons";

const stepButtonClass = "flex items-center justify-center outline-0! enabled:hover:bg-default-100 focus-visible:bg-default-200 focus-visible:text-foreground";

type StepNumberInputProps = Omit<InputProps, "type" | "endContent" | "onChange" | "onValueChange"> & {
  unit?: string;
  onValueChange: (value: string) => void;
};

export function StepNumberInput({ label, unit, onValueChange, onKeyDown, classNames, ...props }: StepNumberInputProps) {
  const ref = useRef<HTMLInputElement>(null);
  const fieldName = props["aria-label"] ?? (typeof label === "string" ? label : tr("数值"));
  const atMinimum = props.min != null && Number(props.value) <= Number(props.min);

  function step(up: boolean) {
    const input = ref.current;
    if (!input || input.readOnly || input.disabled || (!up && atMinimum)) return;
    if (up) input.stepUp();
    else input.stepDown();
    onValueChange(input.value);
    input.focus();
  }

  return (
    <Input {...props} ref={ref} label={label} type="number" onValueChange={onValueChange}
      onKeyDown={event => {
        if (atMinimum && event.key === "ArrowDown") event.preventDefault();
        onKeyDown?.(event);
      }}
      classNames={{
        ...classNames,
        input: clsx("step-number-input", classNames?.input),
        inputWrapper: clsx("group/stepper pr-0 overflow-hidden", classNames?.inputWrapper),
      }}
      endContent={
        <div className="flex h-full shrink-0 items-stretch">
          <div className="invisible grid w-6 grid-rows-2 border-l border-default-300 text-default-500 group-hover/stepper:visible group-focus-within/stepper:visible">
            <button type="button" aria-label={tr("增加{0}", fieldName)} onClick={() => step(true)}
              className={clsx(stepButtonClass, "border-b border-default-300")}>
              <UpOutlined className="h-2.5 w-2.5" />
            </button>
            <button type="button" aria-label={tr("减少{0}", fieldName)} disabled={atMinimum} onClick={() => step(false)}
              className={clsx(stepButtonClass, "disabled:opacity-40 disabled:cursor-not-allowed")}>
              <DownOutlined className="h-2.5 w-2.5" />
            </button>
          </div>
          {unit && <span data-step-unit className="flex items-center border-l border-default-300 px-2 text-xs">{unit}</span>}
        </div>
      }
    />
  );
}
