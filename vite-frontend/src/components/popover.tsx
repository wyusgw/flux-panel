import { Popover as HeroPopover, type PopoverProps } from "@heroui/popover";
import { useModalLayerProps } from "./modal-layer";

export { PopoverTrigger, PopoverContent } from "@heroui/popover";

export function Popover(props: PopoverProps) {
  const layerProps = useModalLayerProps();
  return <HeroPopover {...layerProps} {...props} />;
}
