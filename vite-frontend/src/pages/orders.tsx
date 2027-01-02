import { locale, tr } from "../i18n/index.ts";
import { useState, useEffect, useLayoutEffect, useMemo, useRef } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import {
  Table,
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Chip } from "@heroui/chip";
import { Button } from "@heroui/button";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { QRCodeSVG } from "qrcode.react";
import { showApiErrorToast } from "@/components/error-dialog";
import toast from 'react-hot-toast';

import { getToken } from "@/utils/auth";
import { getOrderName, type OrderSummary } from "@/utils/order-name";
import { EmptyState } from "@/components/empty-state";
import { TablePagination } from "@/components/table-pagination";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { cancelUnrecoverable, getOrderList, resumeRechargeOrder } from "@/api";
import { useOrderTableFilters } from "@/components/order-table-filters";
import { HEADER_COLUMN_CLASS, HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";

interface OrderItem extends OrderSummary {
  id: number;
  orderNo: string;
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

const STATUS_FILTER_OPTIONS = [{ status: 0, text: tr("待支付") }, { status: 1, text: tr("交易完成") }, { status: 2, text: tr("已取消") }];

const getStatusDisplay = (status: number) => {
  switch (status) {
    case 1:
      return { text: tr("交易完成"), color: 'success' as const };
    case 2:
      return { text: tr("已取消"), color: 'danger' as const };
    default:
      return { text: tr("待支付"), color: 'warning' as const };
  }
};

export default function OrdersPage() {
  const [session] = useState(getToken);
  const mounted = useRef(false);
  useLayoutEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const isCurrent = () => mounted.current && session !== null && getToken() === session;
  const [loading, setLoading] = useState(true);
  const [orders, setOrders] = useState<OrderItem[]>([]);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [resuming, setResuming] = useState<string | null>(null);
  const [brokenOrder, setBrokenOrder] = useState<string | null>(null);
  const [checkout, setCheckout] = useState<{ orderNo: string; code: string; amount: number } | null>(null);

  useEffect(() => {
    loadData();
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const res = await getOrderList();
      if (res.code === 0) {
        const items: OrderItem[] = res.data || [];
        setOrders(items);
      } else {
        toast.error(tr(res.msg || "获取订单失败"));
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  };

  const continuePayment = async (orderNo: string, checkOnly = false) => {
    setResuming(orderNo);
    try {
      const res = await resumeRechargeOrder(orderNo, session);
      if (!isCurrent()) return;
      if (res.code === 409 && res.data?.unrecoverableOrderNo === orderNo) {
        setBrokenOrder(orderNo);
      } else if (res.code !== 0) {
        showApiErrorToast(res, tr("获取支付信息失败"));
      } else if (res.data?.orderStatus !== 0) {
        setCheckout(null);
        toast(res.data?.orderStatus === 1 ? tr("订单已支付") : tr("订单已取消"));
        await loadData(false);
      } else if (checkOnly) {
        toast(tr("尚未收到付款通知"));
      } else if (res.data.qrCode) {
        setCheckout({ orderNo, code: res.data.payUrl, amount: Number(res.data.payAmount) });
      } else {
        window.location.assign(res.data.payUrl);
      }
    } finally {
      setResuming(null);
    }
  };

  const { filtered: filteredOrders, headers } = useOrderTableFilters(orders, getTypeText, STATUS_FILTER_OPTIONS, () => setPage(1));

  const pagedOrders = useMemo(() => {
    const start = (page - 1) * pageSize;
    return filteredOrders.slice(start, start + pageSize);
  }, [filteredOrders, page, pageSize]);

  return (
    <div className="management-page orders-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="px-6 h-14 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("我的订单")}</h1>
        </CardHeader>
        <CardBody className="p-6">
          <div className="settings-table-scroll">
            <Table
              removeWrapper
              aria-label={tr("我的订单列表")}
              classNames={{
                base: "w-full",
                table: "w-full management-table",
                ...HEADER_TABLE_CLASS_NAMES,
                emptyWrapper: "p-0",
              }}
            >
              <TableHeader>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.orderNo}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{tr("创建时间")}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{tr("支付时间")}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.info}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.amount}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.type}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{headers.status}</TableColumn>
                <TableColumn className={HEADER_COLUMN_CLASS}>{tr("操作")}</TableColumn>
              </TableHeader>
              <TableBody items={loading ? [] : pagedOrders} emptyContent={<EmptyState loading={loading} className="orders-empty" />}>
                {(order: OrderItem) => {
                  const status = getStatusDisplay(order.orderStatus);
                  return (
                    <TableRow key={order.id}>
                      <TableCell>
                        <span className="font-mono text-xs">{order.orderNo}</span>
                      </TableCell>
                      <TableCell>{formatDate(order.createdTime)}</TableCell>
                      <TableCell>{formatDate(order.paidTime)}</TableCell>
                      <TableCell>{getOrderName(order)}</TableCell>
                      <TableCell>{order.amount} {tr("元")}</TableCell>
                      <TableCell>{getTypeText(order.type)}</TableCell>
                      <TableCell>
                        <Chip color={status.color} size="sm" variant="light">{order.type === 'invite_commission' && order.orderStatus === 0 ? tr("待入账") : status.text}</Chip>
                      </TableCell>
                      <TableCell>
                        {order.type === 'recharge' && order.orderStatus === 0 ? (
                          <Button size="sm" variant="bordered" isLoading={resuming === order.orderNo}
                            isDisabled={resuming !== null} onPress={() => void continuePayment(order.orderNo)}>{tr("继续付款")}</Button>
                        ) : <span className="text-default-500">—</span>}
                      </TableCell>
                    </TableRow>
                  );
                }}
              </TableBody>
            </Table>
          </div>
          <TablePagination
            total={filteredOrders.length}
            page={page}
            pageSize={pageSize}
            onPageChange={setPage}
            onPageSizeChange={(size) => { setPageSize(size); setPage(1); }}
          />
        </CardBody>
      </Card>
      <ConfirmDialog isOpen={brokenOrder !== null} onOpenChange={open => { if (!open) setBrokenOrder(null); }}
        title={tr("取消缺少付款链接的订单")} confirmText={tr("确认取消")} loading={resuming !== null}
        message={tr("订单 {0} 缺少付款链接。取消后可返回商店重新充值。原链接仍可能付款，如已付款请等待到账。", brokenOrder)}
        onConfirm={async () => {
          if (!brokenOrder) return;
          setResuming(brokenOrder);
          try {
            const res = await cancelUnrecoverable(brokenOrder, session);
            if (!isCurrent()) return;
            if (res.code !== 0) { showApiErrorToast(res, tr("取消失败")); return; }
            setBrokenOrder(null);
            setCheckout(null);
            toast(res.data?.orderStatus === 2 ? tr("订单已取消，可返回商店重新充值") : tr("订单状态已变化"));
            await loadData(false);
          } finally { setResuming(null); }
        }}
      />
      <Modal isOpen={checkout !== null} onOpenChange={open => { if (!open) setCheckout(null); }} placement="center">
        <ModalContent>
          <ModalHeader>{tr("扫码支付")}</ModalHeader>
          <ModalBody className="items-center">
            {checkout && <><p>{tr("应付")} {checkout.amount.toFixed(2)} {tr("元")}</p><QRCodeSVG value={checkout.code} size={200} marginSize={2} /></>}
          </ModalBody>
          <ModalFooter>
            {checkout && <Button size="sm" isLoading={resuming === checkout.orderNo}
              onPress={() => void continuePayment(checkout.orderNo, true)}>{tr("我已支付")}</Button>}
          </ModalFooter>
        </ModalContent>
      </Modal>
    </div>
  );
}
