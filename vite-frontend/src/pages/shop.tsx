import { tr } from "../i18n/index.ts";
import { getToken } from '@/utils/auth';
import { TagsOutlined } from "@/components/ant-icons";
import { useState, useEffect, useCallback, useRef } from "react";
import { QRCodeSVG } from "qrcode.react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Popconfirm } from "@/components/popconfirm";
import { Modal, ModalContent, ModalHeader, NoticeHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import toast from 'react-hot-toast';

import { getPackagePlanList, purchasePackage, getUserPackageInfo, redeemPackageCode, createRechargeOrder, cancelUnrecoverable, getRechargeOrderStatus } from "@/api";
import { getCachedConfigs } from "@/config/site";
import { EmptyState } from "@/components/empty-state";
import { HelpTooltip } from "@/components/help-tooltip";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { formatWalletOrderReceipt, type WalletOrderReceipt } from '@/api/wallet-requests';
import { effectivePackageType, isDurationType, packageTypeLabel } from "@/utils/package-type";

interface PackagePlanItem {
  id: number;
  name: string;
  description?: string | null;
  type?: string;
  traffic: number;
  durationDays: number;
  maxRules: number;
  price: number;
}

interface PaymentChannel {
  id: string;
  name: string;
  type: 'epay' | 'epusdt' | 'tokenpay' | 'cryptomus' | 'alipayf2f' | 'wechatnative';
  enabled: boolean;
}

interface QrPayment {
  orderNo: string;
  code: string;
  payAmount: number;
  wechat: boolean;
}

const SUPPORTED_CHANNEL_TYPES: string[] = ['epay', 'epusdt', 'tokenpay', 'cryptomus', 'alipayf2f', 'wechatnative'];

const PAYMENT_TYPE_LABELS: Record<PaymentChannel['type'], string> = {
  epay: 'EPay',
  epusdt: 'EPUSDT',
  tokenpay: 'TokenPay',
  cryptomus: 'Cryptomus',
  alipayf2f: tr("支付宝当面付"),
  wechatnative: tr("微信支付")
};

const NoPaymentIcon = () => (
  <svg width="105" height="102" viewBox="31 8 105 102" fill="none" aria-hidden="true">
    <defs>
      <linearGradient id="no-payment-shadow" x1="0" y1="0" x2="0" y2="1">
        <stop offset="0" stopColor="#939395" />
        <stop offset="1" stopColor="#5f5f60" />
      </linearGradient>
    </defs>
    <ellipse cx="75.700" cy="101.700" rx="44.700" ry="7.700" fill="url(#no-payment-shadow)" />
    <path d="M51 64 40 76h71.500l-11-12H51Z" fill="#7e848b" />
    <path d="M51 31.500a1.500 1.500 0 0 1 1.500-1.500h46.600a1.500 1.500 0 0 1 1.500 1.500V76H51V31.500Z" fill="#aeaeb0" />
    <rect x="58" y="37.500" width="36" height="18.500" rx="1" fill="#9da0a4" />
    <rect x="58" y="63.400" width="36" height="2.500" rx="1.250" fill="#9da0a4" />
    <rect x="58" y="71" width="36" height="2.500" rx="1.250" fill="#9da0a4" />
    <path d="M40 76h71.500v23.500a3 3 0 0 1-3 3H43a3 3 0 0 1-3-3V76Z" fill="#9da0a4" />
    <path d="M60 76h31.400c-.3 3.500-1.800 7-4 7H64c-2.200 0-3.700-3.500-4-7Z" fill="#a7a7aa" />
    <path d="M121.500 9.500c8.300 0 15 5.400 15 12s-6.700 12-15 12c-3 0-5.800-.7-8.100-1.900L108 34l1.400-6.200c-1.800-1.800-2.900-3.900-2.900-6.300 0-6.600 6.700-12 15-12Z" fill="#9da0a4" />
    <path d="m115.500 19.700 1.900 3.300h-3.800l1.900-3.300Z" fill="#aeaeb0" />
    <rect x="119.800" y="19.800" width="3.200" height="3.200" fill="#aeaeb0" />
    <circle cx="127.700" cy="21.400" r="1.700" fill="#aeaeb0" />
  </svg>
);

// 周期套餐显示购买的周期数，不限时套餐只显示类型
const planTypeLabel = (plan: PackagePlanItem) => {
  const type = effectivePackageType(plan.type, plan.durationDays);
  const label = packageTypeLabel(type, plan.durationDays);
  return isDurationType(type) ? `${plan.durationDays} ${label}` : label;
};

const TagIcon = () => (
  <TagsOutlined className="w-4 h-4 text-default-600 flex-shrink-0" />
);

export default function ShopPage() {
  const [session] = useState(getToken);
  const [initialLoadComplete, setInitialLoadComplete] = useState(false);
  const [plans, setPlans] = useState<PackagePlanItem[]>([]);
  const [walletBalance, setWalletBalance] = useState(0);

  const [rechargeAmount, setRechargeAmount] = useState('100.00');
  const [rechargeLoadingKey, setRechargeLoadingKey] = useState<string | null>(null);
  const rechargeBusy = useRef(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const [replacementCheckout, setReplacementCheckout] = useState<{
    channel: PaymentChannel;
    amount: number;
    cancelledOrderNo: string;
    needsCancellation?: boolean;
  } | null>(null);
  const [minRechargeAmount, setMinRechargeAmount] = useState(0);
  const [paymentChannels, setPaymentChannels] = useState<PaymentChannel[]>([]);

  const [redeemInput, setRedeemInput] = useState('');
  const [redeemLoading, setRedeemLoading] = useState(false);
  const [repeatRedemption, setRepeatRedemption] = useState<{ code: string; receipt: WalletOrderReceipt } | null>(null);

  const [currentPackage, setCurrentPackage] = useState<{ packageId: number | null; renewalState: string } | null>(null);
  const [planToPurchase, setPlanToPurchase] = useState<(PackagePlanItem & {
    renewalState?: string;
    receipt?: WalletOrderReceipt;
  }) | null>(null);
  const [purchaseLoading, setPurchaseLoading] = useState(false);
  const [successModalOpen, setSuccessModalOpen] = useState(false);
  // 支付宝当面付：展示收款码并轮询订单状态
  const [qrPay, setQrPay] = useState<QrPayment | null>(null);
  const [qrPaid, setQrPaid] = useState(false);
  const activeQrPayment = useRef<QrPayment | null>(null);
  const [purchasedPlanName, setPurchasedPlanName] = useState('');

  const loadData = useCallback(async () => {
    try {
      const [plansRes, userRes, configs] = await Promise.all([
        getPackagePlanList(),
        getUserPackageInfo(),
        getCachedConfigs(true)
      ]);

      if (plansRes.code === 0) {
        setPlans(plansRes.data || []);
      } else {
        toast.error(tr(plansRes.msg || "获取套餐失败"));
      }

      if (userRes.code === 0 && userRes.data?.userInfo) {
        const { walletBalance, packageId, renewalState } = userRes.data.userInfo;
        setWalletBalance(walletBalance ?? 0);
        setCurrentPackage({ packageId, renewalState });
      }

      setMinRechargeAmount(Number(configs.payment_min_amount) || 0);
      try {
        const channels = JSON.parse(configs.payment_config_json || '[]');
        // 只显示已接入的类型，后台旧配置里不支持的类型即使启用了也不显示
        setPaymentChannels(Array.isArray(channels)
          ? channels.filter((channel: PaymentChannel) => channel.enabled && SUPPORTED_CHANNEL_TYPES.includes(channel.type))
          : []);
      } catch (error) {
        setPaymentChannels([]);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setInitialLoadComplete(true);
    }
  }, []);

  useEffect(() => {
    void loadData();
    return () => { activeQrPayment.current = null; };
  }, [loadData]);

  const checkQrPayment = useCallback(async (payment: QrPayment, manual = false) => {
    if (activeQrPayment.current !== payment) return;
    try {
      const res = await getRechargeOrderStatus(payment.orderNo);
      if (activeQrPayment.current !== payment) return;
      if (res.code === 0 && res.data?.orderStatus === 1) {
        activeQrPayment.current = null;
        setQrPaid(true);
        if (!manual) toast.success(tr("充值成功"));
        void loadData();
      } else if (res.code === 0 && res.data?.orderStatus === 2) {
        activeQrPayment.current = null;
        setQrPay(null);
        toast(tr("充值订单已取消"));
      } else if (manual) {
        if (res.code === 0) toast(tr("尚未收到付款，请完成支付后再试"));
        else toast.error(tr(res.msg || "查询充值状态失败，请重试"));
      }
    } catch {
      if (manual && activeQrPayment.current === payment) toast.error(tr("查询充值状态失败，请重试"));
    }
  }, [loadData]);

  useEffect(() => {
    if (!qrPay || qrPaid) return;
    const deadline = Date.now() + 30 * 60 * 1000;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout>;
    const poll = async () => {
      if (Date.now() >= deadline || cancelled || activeQrPayment.current !== qrPay) return;
      await checkQrPayment(qrPay);
      if (!cancelled && activeQrPayment.current === qrPay) timer = setTimeout(poll, 3000);
    };
    timer = setTimeout(poll, 3000);
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [checkQrPayment, qrPay, qrPaid]);

  const handleRecharge = async (channel: PaymentChannel, replacement?: NonNullable<typeof replacementCheckout>) => {
    const amount = replacement?.amount ?? parseFloat(rechargeAmount);
    if (!amount || amount <= 0) {
      toast.error(tr("请输入有效的充值金额"));
      return;
    }
    if (amount > 99_999_999.99) {
      toast.error(tr("充值金额不能超过 99999999.99 元"));
      return;
    }
    if (amount < minRechargeAmount) {
      toast.error(tr("充值金额不能低于最小充值金额 {0} 元", minRechargeAmount));
      return;
    }

    if (rechargeBusy.current) return;
    rechargeBusy.current = true;
    setRechargeLoadingKey(channel.id);
    try {
      if (replacement?.needsCancellation) {
        const cancelled = await cancelUnrecoverable(replacement.cancelledOrderNo, session);
        if (!mounted.current) return;
        if (cancelled.code !== 0) {
          toast.error(tr(cancelled.msg || "取消订单失败"));
          return;
        }
        if (cancelled.data?.orderStatus !== 2) {
          toast(tr("订单状态已变化，请查看订单"));
          void loadData();
          return;
        }
      }
      const res = await createRechargeOrder(amount, channel.id, undefined, replacement?.cancelledOrderNo, session);
      if (!mounted.current) return;
      if (res.code === 0 && res.data?.payUrl && res.data?.qrCode) {
        const payment: QrPayment = {
          orderNo: res.data.orderNo,
          code: res.data.payUrl,
          payAmount: Number(res.data.payAmount ?? amount),
          wechat: channel.type === 'wechatnative',
        };
        activeQrPayment.current = payment;
        setQrPaid(false);
        setQrPay(payment);
      } else if (res.code === 0 && res.data?.payUrl) {
        window.location.href = res.data.payUrl;
      } else if (res.code === 0 && res.data?.orderStatus === 1) {
        toast.success(tr("该充值订单已支付"));
        void loadData();
      } else if (res.code === 409 && res.data?.unrecoverableOrderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.unrecoverableOrderNo, needsCancellation: true });
      } else if (res.code === 409 && res.data?.cancelledOrderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.cancelledOrderNo });
      } else if (res.code === 0 && res.data?.orderStatus === 2 && res.data?.orderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.orderNo });
      } else {
        toast.error(tr(res.msg || "创建充值订单失败"));
      }
    } catch (error) {
      toast.error(tr("创建充值订单失败"));
    } finally {
      rechargeBusy.current = false;
      if (mounted.current) setRechargeLoadingKey(null);
    }
  };

  const handleRedeem = async (code: string, previousOrderNo?: string) => {
    if (!code) {
      toast.error(tr("请输入兑换码"));
      return;
    }
    setRedeemLoading(true);
    try {
      const res = await redeemPackageCode(code, previousOrderNo, session);
      if (res.code === 409 && res.data?.previousOrderNo) {
        setRepeatRedemption({ code, receipt: res.data });
      } else if (res.code === 0 && res.data?.pending) {
        toast(tr(res.msg || "订单处理中，请稍后查看"));
        setRedeemInput('');
        loadData();
      } else if (res.code === 0) {
        if (res.data?.type === 'balance') {
          toast.success(tr("兑换成功，已到账 {0} 元", res.data.amount));
        } else {
          toast.success(tr("兑换成功"));
        }
        setRedeemInput('');
        loadData();
      } else {
        toast.error(tr(res.msg || "兑换失败"));
      }
    } catch (error) {
      toast.error(tr("兑换失败"));
    } finally {
      setRedeemLoading(false);
    }
  };

  const selectPlan = (plan: PackagePlanItem) => {
    if (!currentPackage || (currentPackage.packageId === plan.id && !currentPackage.renewalState)) {
      toast.error(tr("未能取得当前套餐周期，请刷新后确认"));
      return;
    }
    setPlanToPurchase({ ...plan, renewalState: currentPackage.packageId === plan.id ? currentPackage.renewalState : undefined });
  };

  const confirmPurchase = async () => {
    if (!planToPurchase || purchaseLoading) return;

    setPurchaseLoading(true);
    try {
      const res = await purchasePackage(planToPurchase.id, undefined, planToPurchase.renewalState,
        planToPurchase.receipt?.previousOrderNo, session);
      if (res.code === 409 && res.data?.previousOrderNo) {
        setPlanToPurchase({ ...planToPurchase, receipt: res.data });
      } else if (res.code === 0 && res.data?.pending) {
        // 订单已提交但还在队列里处理，不能当作购买成功
        setPlanToPurchase(null);
        toast(tr(res.msg || "订单处理中，请稍后查看"));
        loadData();
      } else if (res.code === 0) {
        setPlanToPurchase(null);
        setPurchasedPlanName(planToPurchase.name);
        setSuccessModalOpen(true);
        loadData();
      } else {
        toast.error(tr(res.msg || "购买失败"));
        if (res.code === 409) {
          setPlanToPurchase(null);
          loadData();
        }
      }
    } catch (error) {
      toast.error(tr("购买失败"));
    } finally {
      setPurchaseLoading(false);
    }
  };

  if (!initialLoadComplete) return null;

  return (
    <div className="management-page px-4 py-5">
      <Card className="management-table-card mb-3.5">
        <CardHeader className="px-6 py-4 border-b border-default-100"><h1 className="text-base font-semibold text-foreground">{tr("我的钱包")}</h1></CardHeader>
        <CardBody className="p-6 gap-6 lg:gap-9">
          <p className="pt-2 lg:pt-4 text-xl font-semibold text-foreground">{tr("钱包余额:")} {Number(walletBalance)} {tr("元")}</p>

          <div className="rounded-lg border-1 border-default-200">
            <div className="flex h-14 items-center px-6 border-b border-default-200">
              <h2 className="text-base font-semibold text-foreground">{tr("钱包充值")}</h2>
            </div>
            <div className="p-6">
              <div className="inline-flex h-8 max-w-full items-stretch overflow-hidden rounded-md border-1 border-default-300 text-sm">
                <label htmlFor="recharge-amount" className="flex items-center whitespace-nowrap border-r-1 border-default-300 bg-default-100 px-2.75 text-foreground">{tr("充值金额")}</label>
                <input
                  id="recharge-amount"
                  type="number"
                  autoComplete="off"
                  value={rechargeAmount}
                  onChange={(e) => setRechargeAmount(e.target.value)}
                  className="w-44 min-w-0 bg-transparent px-3 text-foreground outline-none focus-visible:ring-1 focus-visible:ring-inset focus-visible:ring-primary"
                />
                <span className="flex items-center border-l-1 border-default-300 bg-default-100 px-2.75 text-foreground">CNY</span>
              </div>
              <p className="mt-4 text-base font-semibold text-foreground">{tr("最小充值金额:")} {minRechargeAmount} {tr("元")}</p>

              {paymentChannels.length > 0 ? (
                <div className="mt-6 grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 gap-3">
                  {paymentChannels.map(channel => (
                    <Button key={channel.id} size="sm" radius="sm" variant="bordered" isDisabled={rechargeLoadingKey !== null} isLoading={rechargeLoadingKey === channel.id}
                      onPress={() => handleRecharge(channel)}>
                      {channel.name || PAYMENT_TYPE_LABELS[channel.type]}
                    </Button>
                  ))}
                </div>
              ) : (
                <div className="flex flex-col items-center justify-center gap-2 pt-4">
                  <NoPaymentIcon />
                  <p className="text-center text-sm leading-[22px] text-foreground">{tr("站点未配置任何支付方式!")}</p>
                </div>
              )}
            </div>
          </div>
        </CardBody>
      </Card>

      <Card className="management-table-card mb-3.5 w-full">
        <CardHeader className="h-14 px-6 py-0 border-b border-default-100"><h2 className="text-base font-semibold text-foreground">{tr("购买套餐")}</h2></CardHeader>
        <CardBody className="p-6">
          {plans.length > 0 ? (
            <div className="flex flex-wrap items-start gap-8 pb-4">
              {plans.map((plan) => (
                <Card key={plan.id} className="w-[179px] max-w-full rounded-lg border border-default-200 bg-transparent shadow-none">
                  <CardHeader className="min-h-[55px] gap-1 border-b border-default-200 px-6 py-3">
                    <h3 className="text-base font-semibold text-foreground [overflow-wrap:anywhere]">{plan.name}</h3>
                    {plan.description?.trim() && <HelpTooltip content={plan.description}>{null}</HelpTooltip>}
                  </CardHeader>
                  <CardBody className="gap-4 p-6">
                    <dl className="space-y-4 text-sm leading-5 text-foreground">
                      <div className="flex items-baseline gap-3">
                        <dt className="shrink-0 font-semibold">{tr("类型")}</dt>
                        <dd>{planTypeLabel(plan)}</dd>
                      </div>
                      <div className="flex items-baseline gap-3">
                        <dt className="shrink-0 font-semibold">{tr("最大规则数")}</dt>
                        <dd>{plan.maxRules ?? 0}</dd>
                      </div>
                      <div className="flex items-baseline gap-3">
                        <dt className="shrink-0 font-semibold">{tr("流量")}</dt>
                        <dd title={plan.traffic > 0 ? undefined : tr("不限流量")}>{(plan.traffic ?? 0).toFixed(2)} GiB</dd>
                      </div>
                    </dl>
                    <Popconfirm placement="bottom" title={tr("购买")} isOpen={planToPurchase?.id === plan.id}
                      loading={purchaseLoading} onConfirm={confirmPurchase} confirmText={planToPurchase?.receipt ? tr("另购一笔") : tr("确定")}
                      onOpenChange={open => {
                        if (open) selectPlan(plan);
                        else setPlanToPurchase(current => current?.id === plan.id ? null : current);
                      }}
                      trigger={
                        <Button size="sm" radius="sm" variant="bordered" className="mt-auto h-auto min-h-8 w-full shrink-0 whitespace-normal rounded-md border px-2 text-sm leading-5">
                          {plan.price > 0 ? tr("点击购买 ({0} 元)", plan.price) : tr("免费领取")}
                        </Button>
                      }>
                      {planToPurchase?.receipt && <p>{formatWalletOrderReceipt(planToPurchase.receipt)}</p>}
                      <p>{plan.price > 0
                        ? tr("从余额支付 {0} 元购买此套餐，请确保余额充足。", plan.price)
                        : tr("确认后即可免费领取「{0}」。", plan.name)}</p>
                      <p className="font-medium">{tr("购买后将覆盖当前套餐")}</p>
                    </Popconfirm>
                  </CardBody>
                </Card>
              ))}
            </div>
          ) : (
            <EmptyState />
          )}
        </CardBody>
      </Card>

      <Card className="management-table-card">
        <CardHeader className="h-14 px-6 py-0 border-b border-default-100"><h2 className="text-base font-semibold text-foreground">{tr("兑换套餐")}</h2></CardHeader>
        <CardBody className="p-6">
          <p className="mb-4 text-sm text-default-600">{tr("如果您有兑换码，则可以免费或低价购买对应的套餐。")}</p>
          <div className="dialog-form flex items-end gap-2">
            <Input
              size="sm"
              autoComplete="off"
              aria-label={tr("兑换码")}
              placeholder={tr("兑换码")}
              value={redeemInput}
              onChange={(e) => setRedeemInput(e.target.value)}
              variant="bordered"
              startContent={<TagIcon />}
              className="min-w-0 max-w-[196px] flex-1"
            />
            <Button size="sm" color="primary" radius="sm" className="dialog-btn" onPress={() => handleRedeem(redeemInput.trim())} isLoading={redeemLoading}>{tr("兑换")}</Button>
          </div>
        </CardBody>
      </Card>

      <ConfirmDialog
        isOpen={replacementCheckout !== null}
        onOpenChange={(open) => { if (!open) setReplacementCheckout(null); }}
        title={tr("确认另开充值订单")}
        message={replacementCheckout && tr("订单 {0} {1}，原链接仍可能付款。如果已经付款，请先查看订单，避免再付一笔。", replacementCheckout.cancelledOrderNo, replacementCheckout.needsCancellation ? tr("缺少付款链接，确认后将在面板取消") : tr("已在面板取消"))}
        confirmText={tr("另开一笔")}
        onConfirm={() => {
          if (!replacementCheckout) return;
          setReplacementCheckout(null);
          void handleRecharge(replacementCheckout.channel, replacementCheckout);
        }}
        loading={rechargeLoadingKey !== null}
      />

      <ConfirmDialog
        isOpen={repeatRedemption !== null}
        onOpenChange={(open) => { if (!open) setRepeatRedemption(null); }}
        title={tr("确认再次兑换")}
        message={repeatRedemption && formatWalletOrderReceipt(repeatRedemption.receipt)}
        confirmText={tr("再次兑换")}
        onConfirm={() => {
          if (!repeatRedemption) return;
          setRepeatRedemption(null);
          void handleRedeem(repeatRedemption.code, repeatRedemption.receipt.previousOrderNo);
        }}
        loading={redeemLoading}
      />

      <Modal isOpen={qrPay !== null} onOpenChange={(open) => {
        if (!open) {
          activeQrPayment.current = null;
          setQrPay(null);
        }
      }}
        size="sm" placement="center" backdrop="opaque" scrollBehavior="inside" isDismissable={false} hideCloseButton
        classNames={{ base: qrPaid ? "notice-dialog" : "max-w-[416px]", body: qrPaid ? "notice-body" : undefined, backdrop: "bg-black/50" }}>
        <ModalContent>
          {(onClose) => (
            <>
              {qrPaid ? <NoticeHeader kind="success">{tr("充值成功")}</NoticeHeader>
                : <ModalHeader>{qrPay?.wechat ? tr("微信扫码支付") : tr("支付宝扫码支付")}</ModalHeader>}
              <ModalBody className={qrPaid ? undefined : "items-center gap-3"}>
                {qrPaid ? (
                  <p>{tr("已到账，当前余额")} {Number(walletBalance)} {tr("元")}</p>
                ) : qrPay && (
                  <>
                    <p className="text-base font-semibold text-foreground">{tr("应付")} {qrPay.payAmount.toFixed(2)} {tr("元")}</p>
                    <div className="rounded-medium bg-white p-3">
                      <QRCodeSVG value={qrPay.code} size={200} marginSize={0} />
                    </div>
                    <p className="text-small text-default-500 text-center">
                      {qrPay.wechat
                        ? tr("请使用微信扫码付款，付款后页面会自动更新。手机上可截图后在微信中识别二维码")
                        : tr("请使用支付宝扫码付款，付款后页面会自动更新")}
                    </p>
                    {!qrPay.wechat && (
                      <Button as="a" href={qrPay.code} size="sm" variant="bordered" className="dialog-btn sm:hidden">{tr("打开支付宝付款")}</Button>
                    )}
                  </>
                )}
              </ModalBody>
              <ModalFooter>
                {!qrPaid && qrPay && (
                  <Button size="sm" variant="bordered" className="dialog-btn"
                    onPress={() => checkQrPayment(qrPay, true)}>{tr("我已支付")}</Button>
                )}
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>{qrPaid ? tr("知道了") : tr("关闭")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <Modal isOpen={successModalOpen} onOpenChange={setSuccessModalOpen} size="sm" placement="center" backdrop="opaque"
        scrollBehavior="inside" hideCloseButton classNames={{ base: "notice-dialog", body: "notice-body", backdrop: "bg-black/50" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <NoticeHeader kind="success">{tr("购买成功")}</NoticeHeader>
              <ModalBody>
                <p className="break-words">{tr("已购买「")}{purchasedPlanName}」。</p>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>{tr("知道了")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
