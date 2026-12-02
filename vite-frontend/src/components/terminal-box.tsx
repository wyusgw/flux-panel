import { useState, type ReactNode } from "react";
import { ResizeHandle, type ResizeSize } from "@/components/resize-handle";

// 终端命令行风格的输出框：固定深色底、等宽字体，不随亮色/暗色主题变化。
// 转发/隧道诊断（tcp-ping-diagnosis.tsx）与网络诊断（looking-glass.tsx）共用。
export const TERM_TEXT = 'text-[#c9d1d9]';
export const TERM_DIM = 'text-[#8b949e]';
export const TERM_ERR = 'text-[#ff7b72]';

export function TerminalBox({ children, className = '', resizeFromHeight }: {
  children: ReactNode;
  className?: string;
  resizeFromHeight?: number;
}) {
  const [size, setSize] = useState<ResizeSize>();
  const style = resizeFromHeight === undefined ? undefined : {
    ...size,
    maxHeight: size ? '70dvh' : `min(${resizeFromHeight}px, 70dvh)`,
  };

  if (resizeFromHeight !== undefined) {
    return (
      <div data-resize-target style={style} className={`relative flex w-full max-w-full min-w-[min(12rem,100%)] min-h-10 overflow-hidden rounded-md bg-[#0d1117] ${className}`}>
        <div className="w-full min-w-0 overflow-auto px-3 py-2 pr-6 font-mono text-xs leading-relaxed whitespace-pre">
          {children}
        </div>
        <div className="text-slate-300">
          <ResizeHandle label="调整诊断结果框大小" onResize={setSize} />
        </div>
      </div>
    );
  }

  return (
    <div className={`w-full min-w-0 font-mono text-xs leading-relaxed bg-[#0d1117] rounded-md px-3 py-2.5 overflow-x-auto whitespace-pre ${className}`}>
      {children}
    </div>
  );
}
