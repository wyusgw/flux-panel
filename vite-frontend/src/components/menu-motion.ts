import type { Variants } from "framer-motion";

export const menuVariants: Variants = {
  initial: { opacity: 0, scale: 0.975 },
  enter: {
    opacity: 1,
    scale: 1,
    transition: {
      scale: { type: "tween", duration: 0.26, ease: [0.22, 0.68, 0.18, 1] },
      opacity: { duration: 0.18, ease: "easeInOut" },
    },
  },
  exit: {
    opacity: 0,
    scale: 0.985,
    transition: { type: "tween", duration: 0.16, ease: "easeInOut" },
  },
};
