import { Select as HeroSelect, type SelectProps } from "@heroui/select";
import { useReducedMotion } from "framer-motion";

import { menuVariants } from "./menu-motion";

export { SelectItem } from "@heroui/select";

export function Select<T extends object>({ popoverProps, disableAnimation, ...props }: SelectProps<T>) {
  const reducedMotion = useReducedMotion();
  return (
    <HeroSelect
      disableSelectorIconRotation
      {...props}
      disableAnimation={reducedMotion || disableAnimation}
      popoverProps={{ ...popoverProps, motionProps: { variants: menuVariants, ...popoverProps?.motionProps } }}
    />
  );
}
