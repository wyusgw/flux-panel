import { Dropdown as HeroDropdown, type DropdownProps } from "@heroui/dropdown";
import { useReducedMotion } from "framer-motion";
import { menuVariants } from "./menu-motion";

export { DropdownTrigger, DropdownMenu, DropdownItem, DropdownSection } from "@heroui/dropdown";

export function Dropdown({ motionProps, disableAnimation, ...props }: DropdownProps) {
  const reducedMotion = useReducedMotion();
  return (
    <HeroDropdown
      {...props}
      disableAnimation={reducedMotion || disableAnimation}
      motionProps={{ variants: menuVariants, ...motionProps }}
    />
  );
}
