import { tr } from "../i18n/index.ts";
import { LeftOutlined, RightOutlined } from "@/components/ant-icons";
import { Select, SelectItem } from "@/components/select";
import { Button } from "@heroui/button";

interface TablePaginationProps {
  total: number;
  page: number;
  pageSize: number;
  onPageChange: (page: number) => void;
  onPageSizeChange: (size: number) => void;
  pageSizeOptions?: number[];
  className?: string;
}

export const TablePagination = ({
  total,
  page,
  pageSize,
  onPageChange,
  onPageSizeChange,
  className = "px-4 py-3",
  pageSizeOptions = [10, 20, 50]
}: TablePaginationProps) => {
  const totalPages = Math.max(1, Math.ceil(total / pageSize));

  // 没有数据时不显示分页
  if (total === 0) return null;

  return (
    <div className={`flex items-center justify-end gap-3 text-sm text-default-500 flex-wrap ${className}`}>
      <span>{tr("共")} {total} {tr("条", total)}</span>
      <div className="flex items-center gap-1">
        <Button
          isIconOnly
          size="sm"
          variant="light"
          isDisabled={page <= 1}
          onPress={() => onPageChange(page - 1)}
          aria-label={tr("上一页")}
        >
          <LeftOutlined />
        </Button>
        <span className={`min-w-[32px] h-8 px-2 flex items-center justify-center rounded-md text-primary font-medium border-1 border-primary`}>
          {page}
        </span>
        <Button
          isIconOnly
          size="sm"
          variant="light"
          isDisabled={page >= totalPages}
          onPress={() => onPageChange(page + 1)}
          aria-label={tr("下一页")}
        >
          <RightOutlined />
        </Button>
      </div>
      <Select
        size="sm"
        className="w-28"
        variant="bordered"
        classNames={{ trigger: 'border-1' }}
        aria-label={tr("每页条数")}
        selectedKeys={[String(pageSize)]}
        onSelectionChange={(keys) => {
          const value = Array.from(keys)[0];
          if (value) onPageSizeChange(Number(value));
        }}
      >
        {pageSizeOptions.map((size) => (
          <SelectItem key={String(size)}>{tr("{0} 条/页", size)}</SelectItem>
        ))}
      </Select>
    </div>
  );
};
