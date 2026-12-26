import type { ReactNode } from 'react';

// 顶部提示的圆形图标填满 16px，弹窗和表单仍保留原有的边距。
function StatusIcon({ compact, color, children }: { compact: boolean; color: string; children: ReactNode }) {
  return (
    <svg className={`toast-icon ${color}`} viewBox={compact ? '1 1 22 22' : '0 0 24 24'} aria-hidden="true">
      <circle cx="12" cy="12" r="11" fill="currentColor" />
      {children}
    </svg>
  );
}

export const ToastInfoIcon = () => (
  <StatusIcon compact color="text-[#6f9bff] dark:text-[#1768dc]">
    <circle cx="12" cy="7.4" r="1.5" fill="#15161a" />
    <rect x="10.7" y="10.2" width="2.6" height="7.6" rx="1.3" fill="#15161a" />
  </StatusIcon>
);

export const ToastSuccessIcon = ({ compact = false }: { compact?: boolean }) => (
  <StatusIcon compact={compact} color={compact ? 'text-[#1f9d2f] dark:text-[#48aa19]' : 'text-[#1f9d2f]'}>
    <path d={compact ? 'M8.1 11.7l3 3.8 4.7-6.6' : 'M7.8 12.4l2.8 2.8 5.6-5.8'} fill="none" stroke="#15161a"
      strokeWidth={compact ? 1.65 : 2.2} strokeLinecap={compact ? 'butt' : 'round'} strokeLinejoin="round" />
  </StatusIcon>
);

export const ToastErrorIcon = ({ compact = false }: { compact?: boolean }) => (
  <StatusIcon compact={compact} color="text-[#e5484d]">
    <path d="M8.8 8.8l6.4 6.4M15.2 8.8l-6.4 6.4" fill="none" stroke="#15161a"
      strokeWidth={compact ? 1.65 : 2.2} strokeLinecap="round" />
  </StatusIcon>
);

export const ToastWarningIcon = () => (
  <StatusIcon compact color="text-[#f5a623]">
    <rect x="10.7" y="6.5" width="2.6" height="7.6" rx="1.3" fill="#15161a" />
    <circle cx="12" cy="16.8" r="1.5" fill="#15161a" />
  </StatusIcon>
);
