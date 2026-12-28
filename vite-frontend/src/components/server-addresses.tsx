import { tr } from "../i18n/index.ts";
import type { ComponentProps } from "react";
import { Textarea } from "@heroui/input";

export function serverAddresses(value: string) {
  return [...new Set(value.split(/[,，\r\n]+/).map(host => host.trim()).filter(Boolean))].join(",");
}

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

type Props = { addressHint?: string; value: string; onChange: (value: string) => void; error?: string };

export function ServerAddresses({ addressHint, value, onChange, error }: Props) {
  return (
    <AddressTextarea
      label={tr("服务器 IP / 域名")}
      placeholder={addressHint || tr("留空时自动识别设备 IP")}
      value={value.replace(/[,，]/g, "\n")}
      onValueChange={onChange}
      isInvalid={!!error}
      errorMessage={error}
    />
  );
}
