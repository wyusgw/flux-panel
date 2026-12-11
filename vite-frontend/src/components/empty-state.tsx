import { NoDataIcon } from "@/components/icons";

interface EmptyStateProps {
  text?: string;
  className?: string;
  /** 紧凑尺寸：图标和文字更小，用于下拉框等空间有限的位置 */
  compact?: boolean;
  loading?: boolean;
}

export const EmptyState = ({ text = "暂无数据", className, compact = false, loading = false }: EmptyStateProps) => (
  <div role={loading ? "status" : undefined} className={`flex flex-col items-center justify-center gap-2 ${className ?? (compact ? 'py-3' : 'py-12')}`}>
    <NoDataIcon loading={loading} className={`${compact ? 'w-12' : loading ? 'w-14' : 'w-16'} h-auto ${loading ? 'overflow-visible dark:opacity-40' : ''}`} />
    <p aria-hidden={loading || undefined} className={`${compact || loading ? 'text-xs' : 'text-sm'} ${loading ? 'dark:opacity-40' : ''} text-default-400 dark:text-[#595959]`}>{text}</p>
    {loading && <span className="sr-only">加载中…</span>}
  </div>
);
