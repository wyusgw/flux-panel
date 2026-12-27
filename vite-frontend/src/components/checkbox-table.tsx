import { Table, type TableProps } from "@heroui/table";
import { useRef, type SyntheticEvent } from "react";

// HeroUI 的行点击和复选框共用 onSelectionChange。只接受复选框触发的变更，
// 不拦截事件，让行内的按钮、链接和拖动手柄照常工作。
export function CheckboxTable({ onSelectionChange, checkboxesProps, classNames, ...props }: TableProps) {
  const fromCheckbox = useRef(false);

  function trackCheckbox(event: SyntheticEvent) {
    const target = event.target;
    fromCheckbox.current = target instanceof Element && !!target.closest(".table-selection-checkbox");
    if (fromCheckbox.current) queueMicrotask(() => { fromCheckbox.current = false; });
  }

  return (
    <div className="contents" onClickCapture={trackCheckbox} onChangeCapture={trackCheckbox}
      onKeyDownCapture={trackCheckbox} onPointerUpCapture={trackCheckbox}>
      <Table
        {...props}
        classNames={{ ...classNames, tr: ["cursor-default", classNames?.tr] }}
        checkboxesProps={{ ...checkboxesProps, className: "table-selection-checkbox m-0 p-0" }}
        onSelectionChange={keys => {
          if (fromCheckbox.current) onSelectionChange?.(keys);
        }}
      />
    </div>
  );
}
