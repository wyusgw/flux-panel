import { createContext, useContext } from "react";

export const InsideModal = createContext(false);

// HeroUI 将浮层挂到 body。用 React Aria 的顶层标记，避免弹窗把自己的浮层当成背景隐藏。
export function useModalLayerProps() {
  return useContext(InsideModal) ? { "data-react-aria-top-layer": "true" } : {};
}
