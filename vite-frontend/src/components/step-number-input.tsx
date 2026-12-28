import { tr } from "../i18n/index.ts";
import { useRef } from "react";
import clsx from "clsx";
import { Input, type InputProps } from "@heroui/input";
import { DownOutlined, UpOutlined } from "@/components/ant-icons";

type StepNumberInputProps = Omit<InputProps, "type" | "endContent" | "onChange" | "onValueChange"> & {
  unit?: string;
  onValueChange: (value: string) => void;
};

export function StepNumberInput({ label, unit, onValueChange, classNames, ...props }: StepNumberInputProps) {
  const ref = useRef<HTMLInputElement>(null);
  const fieldName = props["aria-label"] ?? (typeof label === "string" ? label : tr("数值"));

  function step(up: boolean) {
    const input = ref.current;
    if (!input || input.readOnly || input.disabled) return;
    if (up) input.stepUp();
    else input.stepDown();
    onValueChange(input.value);
    input.focus();
  }

  return (
    <Input {...props} ref={ref} label={label} type="number" onValueChange={onValueChange}
      classNames={{
        ...classNames,
        input: clsx("step-number-input", classNames?.input),
        inputWrapper: clsx("group/stepper pr-0 overflow-hidden", classNames?.inputWrapper),
      }}
      endContent={
        <div className="flex h-full shrink-0 items-stretch">
          <div className="invisible grid w-6 grid-rows-2 border-l border-default-300 text-default-500 group-hover/stepper:visible group-focus-within/stepper:visible">
            <button type="button" aria-label={tr("增加{0}", fieldName)} onClick={() => step(true)}
              className="flex items-center justify-center border-b border-default-300 hover:bg-default-100">
              <UpOutlined className="h-2.5 w-2.5" />
            </button>
            <button type="button" aria-label={tr("减少{0}", fieldName)} onClick={() => step(false)}
              className="flex items-center justify-center hover:bg-default-100">
              <DownOutlined className="h-2.5 w-2.5" />
            </button>
          </div>
          {unit && <span className="flex items-center border-l border-default-300 px-2 text-xs">{unit}</span>}
        </div>
      }
    />
  );
}
