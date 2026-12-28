import { tr } from "../i18n/index.ts";
import { LoadingPetals, NoDataIcon } from "@/components/icons";

interface EmptyStateProps {
  text?: string;
  className?: string;
  /** 紧凑尺寸：图标和文字更小，用于下拉框等空间有限的位置 */
  compact?: boolean;
  loading?: boolean;
}

export const EmptyState = ({ text = tr("暂无数据"), className, compact = false, loading = false }: EmptyStateProps) => (
  <div role={loading ? "status" : undefined} className={`empty-state flex flex-col items-center justify-center gap-2 ${className ?? (compact ? 'py-3' : 'py-12')}`}>
    {loading ? (
      <svg aria-hidden="true" viewBox="-12 -12 24 24" className="h-6 w-6">
        <LoadingPetals />
      </svg>
    ) : (
      <>
        <NoDataIcon className={`${compact ? 'w-12' : 'w-16'} h-auto`} />
        <p className={`${compact ? 'text-xs' : 'text-sm'} text-default-400 dark:text-[#595959]`}>{text}</p>
      </>
    )}
    {loading && <span className="sr-only">{tr("加载中…")}</span>}
  </div>
);
