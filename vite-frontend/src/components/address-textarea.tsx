import type { ComponentProps } from "react";
import { Textarea } from "@heroui/input";

export function AddressTextarea(props: ComponentProps<typeof Textarea>) {
  return (
    <Textarea
      labelPlacement="outside-top"
      size="sm"
      variant="bordered"
      autoComplete="off"
      disableAutosize
      rows={3}
      classNames={{
        inputWrapper: "p-0",
        input: "h-[4.5rem] min-h-[calc(2rem-2px)] resize-y px-2 py-1",
      }}
      {...props}
    />
  );
}
