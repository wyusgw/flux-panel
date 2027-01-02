import { locale, tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { ManualEntryButton } from "@/components/manual-entry-button";
import { useState, useEffect, useMemo, useCallback } from "react";
import { ToolbarDeleteIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import {
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Dropdown, DropdownTrigger, DropdownMenu, DropdownItem } from "@/components/dropdown";
import { Chip } from "@heroui/chip";
import { showApiErrorToast } from "@/components/error-dialog";
import toast from 'react-hot-toast';
import { useOrderTableFilters } from "@/components/order-table-filters";
import { HEADER_COLUMN_CLASS, HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";

import { getOrderName, type OrderSummary } from "@/utils/order-name";
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { TablePagination } from "@/components/table-pagination";
import { getAdminOrderList, batchDeleteOrders, updateOrderStatus } from "@/api";

interface OrderItem extends OrderSummary {
  id: number;
  orderNo: string;
  userId: number;
  userName?: string;
  amount: number;
  orderStatus: number;
  paidTime?: number;
  createdTime: number;
}

const formatDate = (timestamp?: number): string => {
  if (!timestamp) return '-';
  return new Date(timestamp).toLocaleString(locale);
};

const getTypeText = (type: string): string => {
  switch (type) {
    case 'package':
      return tr("余额消费");
    case 'recharge':
      return tr("钱包充值");
    case 'invite_manual':
      return tr("邀请记账");
    case 'wallet_manual':
      return tr("钱包记账");
    case 'manual':
      return tr("手动记账");
    case 'invite_commission':
      return tr("邀请返佣");
    case 'redeem_balance':
      return tr("兑换余额");
    default:
      return type;
  }
};


const STATUS_OPTIONS = [
  { status: 0, text: tr("待支付"), color: 'warning' as const },
  { status: 1, text: tr("已支付"), color: 'success' as const },
  { status: 2, text: tr("已取消"), color: 'danger' as const }
];

const getStatusDisplay = (status: number) => STATUS_OPTIONS.find(o => o.status === status) || STATUS_OPTIONS[0];

export default function OrderManagementPage() {
  const [loading, setLoading] = useState(true);
  const [orders, setOrders] = useState<OrderItem[]>([]);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [selectedKeys, setSelectedKeys] = useState(new Set<string>());

  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [deleteTargetIds, setDeleteTargetIds] = useState<number[]>([]);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [statusChangeTarget, setStatusChangeTarget] = useState<{ order: OrderItem; status: number } | null>(null);
  const [statusChangeLoading, setStatusChangeLoading] = useState(false);

  const loadOrders = useCallback(async () => {
    setLoading(true);
    try {
      const res = await getAdminOrderList();
      if (res.code === 0) {
        setOrders(res.data || []);
      } else {
        toast.error(tr(res.msg || "获取订单失败"));
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadOrders();
  }, [loadOrders]);

  const changePage = (value: number) => {
    setPage(value);
    setSelectedKeys(new Set());
  };

  const { filtered: filteredOrders, headers } = useOrderTableFilters(orders, getTypeText, STATUS_OPTIONS, () => changePage(1));
  const lastPage = Math.max(1, Math.ceil(filteredOrders.length / pageSize));
  useEffect(() => {
    setPage(current => Math.min(current, lastPage));
  }, [lastPage]);

  const pagedOrders = useMemo(() => {
    const start = (page - 1) * pageSize;
    return filteredOrders.slice(start, start + pageSize);
  }, [filteredOrders, page, pageSize]);

  const selectedIds = pagedOrders.filter(order => selectedKeys.has(String(order.id))).map(order => order.id);

  const openDeleteModal = (ids: number[]) => {
    setDeleteTargetIds(ids);
    setDeleteModalOpen(true);
  };

  // 已支付的充值订单不能再改（余额不会退回）；已取消的要先改回待支付，才能标记已支付并加值
  const statusDisabledKeys = (order: OrderItem) => {
    if (order.type === 'wallet_manual' || order.type === 'invite_commission' || order.type === 'invite_manual' || (order.type === 'recharge' && order.orderStatus === 1)) return STATUS_OPTIONS.map((opt) => String(opt.status));
    if (order.type === 'recharge' && order.orderStatus === 2) return ['2', '1'];
    return [String(order.orderStatus)];
  };

  const requestStatusChange = (order: OrderItem, status: number) => {
    if (status === order.orderStatus) return;
    setStatusChangeTarget({ order, status });
  };

  const confirmStatusChange = async () => {
    if (!statusChangeTarget) return;
    setStatusChangeLoading(true);
    try {
      const res = await updateOrderStatus(statusChangeTarget.order.id, statusChangeTarget.status);
      if (res.code === 0) {
        toast.success(tr("状态已更新"));
        setStatusChangeTarget(null);
        loadOrders();
      } else {
        showApiErrorToast(res, tr("更新失败"));
      }
    } catch (error) {
      toast.error(tr("更新失败"));
    } finally {
      setStatusChangeLoading(false);
    }
  };

  const confirmDelete = async () => {
    if (deleteTargetIds.length === 0) return;
    setDeleteLoading(true);
    try {
      const res = await batchDeleteOrders(deleteTargetIds);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteModalOpen(false);
        setSelectedKeys(new Set([]));
        loadOrders();
      } else {
        showApiErrorToast(res, tr("删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    } finally {
      setDeleteLoading(false);
    }
  };

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("管理订单")}</h1>
        </CardHeader>
        <CardBody className="p-6 space-y-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            <ManualEntryButton account="wallet" loading={loading} onSaved={() => {
              changePage(1);
              return loadOrders();
            }} />
            <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} isDisabled={selectedIds.length === 0} onPress={() => openDeleteModal(selectedIds)}>{tr("删除选中")}</Button>
          </div>
          <div>
          <div className="settings-table-scroll border-b border-default-100">
            <CheckboxTable
              removeWrapper
              aria-label={tr("订单管理列表")}
              selectionMode="multiple"
              selectedKeys={selectedKeys}
              onSelectionChange={keys => setSelectedKeys(new Set(
                keys === "all" ? pagedOrders.map(row => String(row.id)) : Array.from(keys, String)
              ))}
              classNames={{ base: "w-full", table: "w-full min-w-[1100px] management-table-selectable ordermanagement-table", ...HEADER_TABLE_CLASS_NAMES }}
            >
              <TableHeader>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.orderNo}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.user}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{tr("创建时间")}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{tr("支付时间")}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.info}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.amount}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.type}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.status}</TableColumn>
                <TableColumn>{tr("操作")}</TableColumn>
              </TableHeader>
              <TableBody items={loading ? [] : pagedOrders} emptyContent={<EmptyState loading={loading} />}>
                {(order: OrderItem) => {
                  const status = getStatusDisplay(order.orderStatus);
                  return (
                    <TableRow key={String(order.id)}>
                      <TableCell>
                        <span className="font-mono text-xs">{order.orderNo}</span>
                      </TableCell>
                      <TableCell>{order.userName || `#${order.userId}`}</TableCell>
                      <TableCell>{formatDate(order.createdTime)}</TableCell>
                      <TableCell>{formatDate(order.paidTime)}</TableCell>
                      <TableCell><div className="max-w-md whitespace-pre-wrap break-all">{getOrderName(order)}</div></TableCell>
                      <TableCell>{order.amount} {tr("元")}</TableCell>
                      <TableCell>{getTypeText(order.type)}</TableCell>
                      <TableCell>
                        <Dropdown>
                          <DropdownTrigger>
                            <Chip
                              color={status.color}
                              size="sm"
                              variant="light"
                              className="cursor-pointer"
                            >
                              {order.type === 'invite_commission' && order.orderStatus === 0 ? tr("待入账") : status.text}
                            </Chip>
                          </DropdownTrigger>
                          <DropdownMenu
                            aria-label={tr("更改订单状态")}
                            disabledKeys={statusDisabledKeys(order)}
                            onAction={(key) => requestStatusChange(order, Number(key))}
                          >
                            {STATUS_OPTIONS.map((opt) => (
                              <DropdownItem key={opt.status}>{opt.text}</DropdownItem>
                            ))}
                          </DropdownMenu>
                        </Dropdown>
                      </TableCell>
                      <TableCell>
                        <div className="flex">
                          <Button size="sm" variant="bordered" className="h-8 w-8 min-w-8 px-0" aria-label={tr("删除订单")} isIconOnly onPress={() => openDeleteModal([order.id])}>
                            <ToolbarDeleteIcon />
                          </Button>
                        </div>
                      </TableCell>
                    </TableRow>
                  );
                }}
              </TableBody>
            </CheckboxTable>
          </div>
          <TablePagination
            total={filteredOrders.length}
            page={page}
            pageSize={pageSize}
            onPageChange={changePage}
            onPageSizeChange={(size) => { setPageSize(size); changePage(1); }}
          />
        </div>
          </CardBody>
      </Card>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title={tr("删除订单")}
        message={<>{tr("你确定要删除选中的")} {deleteTargetIds.length} {tr("条订单吗？删除不会撤销已入账的金额。", deleteTargetIds.length)}</>}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <ConfirmDialog
        isOpen={!!statusChangeTarget}
        onOpenChange={(open) => { if (!open) setStatusChangeTarget(null); }}
        title={tr("确认更改状态")}
        message={
          statusChangeTarget ? (
            <>
              <p>
                {tr("将订单")} <span className="font-mono">{statusChangeTarget.order.orderNo}</span> {tr("的状态改为「{0}」？", getStatusDisplay(statusChangeTarget.status).text)}
              </p>
              {statusChangeTarget.order.type === 'recharge' && statusChangeTarget.status === 1 && statusChangeTarget.order.orderStatus === 0 && (
                <p className="text-warning mt-2">{tr("该订单为充值订单，标记为已支付会同时给对应用户的钱包余额加值")} {statusChangeTarget.order.amount} {tr("元。")}</p>
              )}
              {statusChangeTarget.order.orderStatus === 1 && statusChangeTarget.status !== 1 && (
                <p className="text-warning mt-2">{tr("该订单当前已是已支付状态，更改状态不会自动扣回已加值的余额或已发放的套餐权益。")}</p>
              )}
            </>
          ) : null
        }
        confirmText={tr("确定")}
        onConfirm={confirmStatusChange}
        loading={statusChangeLoading}
      />
    </div>
  );
}
