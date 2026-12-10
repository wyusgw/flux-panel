import type { Variants } from "framer-motion";

export const menuVariants: Variants = {
  initial: { opacity: 0, scale: 0.985 },
  enter: {
    opacity: 1,
    scale: 1,
    transition: {
      type: "tween", duration: 0.24, ease: [0.32, 0, 0.24, 1],
    },
  },
  exit: {
    opacity: 0,
    scale: 0.985,
    transition: { type: "tween", duration: 0.18, ease: "easeInOut" },
  },
};
