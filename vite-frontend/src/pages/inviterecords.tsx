import { getInviteInfo } from "@/utils/order-name";
import { locale, tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { ManualEntryButton } from "@/components/manual-entry-button";
import { useEffect, useState } from "react";
import { Button } from "@heroui/button";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Chip } from "@heroui/chip";
import { TableHeader, TableColumn, TableBody, TableRow, TableCell } from "@heroui/table";
import { showApiErrorToast } from "@/components/error-dialog";
import toast from "react-hot-toast";
import { archiveInviteRecords, getInviteRecords } from "@/api";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { EmptyState } from "@/components/empty-state";
import { useOrderTableFilters } from "@/components/order-table-filters";
import { HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";
import { TablePagination } from "@/components/table-pagination";
import { ToolbarDeleteIcon } from "@/components/toolbar-icons";

interface InviteRecord {
  id: number;
  orderNo: string;
  userId: number;
  userName?: string;
  createdTime: number;
  info?: string | null;
  amount: number;
  type: "invite_commission" | "invite_manual";
  orderStatus: number;
}

const typeText = (type: string) => type === "invite_manual" ? tr("手动记账") : tr("邀请返佣");
const statuses = [
  { status: 0, text: tr("待入账"), color: "warning" as const },
  { status: 1, text: tr("已完成"), color: "success" as const },
  { status: 2, text: tr("已取消"), color: "danger" as const },
];

export default function InviteRecordsPage() {
  const [records, setRecords] = useState<InviteRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [selected, setSelected] = useState(new Set<string>());
  const [deleteIds, setDeleteIds] = useState<number[]>([]);
  const [saving, setSaving] = useState(false);

  const changePage = (value: number) => {
    setPage(value);
    setSelected(new Set());
  };
  const { filtered, headers } = useOrderTableFilters(records, typeText, statuses, () => changePage(1), getInviteInfo);
  const currentPage = Math.min(page, Math.max(1, Math.ceil(filtered.length / pageSize)));
  const rows = filtered.slice((currentPage - 1) * pageSize, currentPage * pageSize);
  const selectedIds = rows.filter(row => selected.has(String(row.id))).map(row => row.id);

  const loadRecords = async () => {
    setLoading(true);
    try {
      const res = await getInviteRecords();
      if (res.code !== 0) {
        toast.error(tr(res.msg || "获取邀请记录失败"));
        return;
      }
      setRecords((res.data || []).map((row: InviteRecord) => ({
        ...row,
        userName: row.userName ? `${row.userName} (#${row.userId})` : `#${row.userId}`,
      })));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { void loadRecords(); }, []);

  const confirmDelete = async () => {
    if (saving || !deleteIds.length) return;
    setSaving(true);
    try {
      const res = await archiveInviteRecords(deleteIds);
      if (res.code !== 0) return showApiErrorToast(res, tr("删除失败"));
      toast.success(tr("删除成功"));
      setRecords(prev => prev.filter(row => !deleteIds.includes(row.id)));
      setSelected(new Set());
      setDeleteIds([]);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("管理邀请记录")}</h1>
        </CardHeader>
        <CardBody className="p-6 space-y-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            <ManualEntryButton account="commission" loading={loading} onSaved={() => {
              changePage(1);
              return loadRecords();
            }} />
            <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />}
              isDisabled={!selectedIds.length} onPress={() => setDeleteIds(selectedIds)}>{tr("删除选中")}</Button>
          </div>
          <div>
            <div className="settings-table-scroll border-b border-default-100">
              <CheckboxTable removeWrapper aria-label={tr("邀请记录")} selectionMode="multiple"
                selectedKeys={selected}
                onSelectionChange={keys => setSelected(new Set(
                  keys === "all" ? rows.map(row => String(row.id)) : Array.from(keys, String)
                ))}
                classNames={{ ...HEADER_TABLE_CLASS_NAMES, table: "w-full min-w-[920px] management-table-selectable inviterecords-table" }}
              >
                <TableHeader>
                  <TableColumn>{headers.user}</TableColumn>
                  <TableColumn>{tr("创建时间")}</TableColumn>
                  <TableColumn>{headers.info}</TableColumn>
                  <TableColumn>{headers.amount}</TableColumn>
                  <TableColumn>{headers.type}</TableColumn>
                  <TableColumn>{headers.status}</TableColumn>
                  <TableColumn>{tr("操作")}</TableColumn>
                </TableHeader>
                <TableBody items={loading ? [] : rows} emptyContent={<EmptyState loading={loading} />}>
                  {row => {
                    const status = statuses.find(option => option.status === row.orderStatus);
                    return (
                      <TableRow key={String(row.id)} textValue={tr("{0} {1} {2} 元", row.userName, typeText(row.type), row.amount)}>
                        <TableCell>{row.userName}</TableCell>
                        <TableCell className="whitespace-nowrap">{new Date(row.createdTime).toLocaleString(locale)}</TableCell>
                        <TableCell><div className="max-w-md whitespace-pre-wrap break-all">{getInviteInfo(row)}</div></TableCell>
                        <TableCell>{row.amount} {tr("元")}</TableCell>
                        <TableCell>{typeText(row.type)}</TableCell>
                        <TableCell>
                          {row.type === "invite_commission" && (
                            <Chip size="sm" variant="light" color={status?.color}>{status?.text ?? tr("未知")}</Chip>
                          )}
                        </TableCell>
                        <TableCell>
                          <Button size="sm" isIconOnly variant="bordered" className="h-8 w-8 min-w-8 px-0" aria-label={tr("删除邀请记录")}
                            onPress={() => setDeleteIds([row.id])}><ToolbarDeleteIcon /></Button>
                        </TableCell>
                      </TableRow>
                    );
                  }}
                </TableBody>
              </CheckboxTable>
            </div>
            <TablePagination total={filtered.length} page={currentPage} pageSize={pageSize}
              onPageChange={changePage} onPageSizeChange={size => { setPageSize(size); changePage(1); }} />
          </div>
        </CardBody>
      </Card>
      <ConfirmDialog isOpen={deleteIds.length > 0} onOpenChange={open => { if (!open && !saving) setDeleteIds([]); }}
        title={tr("删除邀请记录")} message={<>{tr("确定删除选中的")} {deleteIds.length} {tr("条邀请记录吗？记录会从订单列表一并隐藏，不影响钱包余额和返佣结算。", deleteIds.length)}</>}
        onConfirm={confirmDelete} loading={saving} />
    </div>
  );
}
