import { Select as HeroSelect, type SelectProps } from "@heroui/select";
import { useReducedMotion } from "framer-motion";

import { menuVariants } from "./menu-motion";
import { useModalLayerProps } from "./modal-layer";

export { SelectItem } from "@heroui/select";

export function Select<T extends object>({ popoverProps, disableAnimation, ...props }: SelectProps<T>) {
  const reducedMotion = useReducedMotion();
  const layerProps = useModalLayerProps();
  return (
    <HeroSelect
      disableSelectorIconRotation
      {...props}
      disableAnimation={reducedMotion || disableAnimation}
      popoverProps={{ ...layerProps, ...popoverProps, motionProps: { variants: menuVariants, ...popoverProps?.motionProps } }}
    />
  );
}
