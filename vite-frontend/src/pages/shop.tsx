import { getToken } from '@/utils/auth';
import { TagsOutlined } from "@/components/ant-icons";
import { useState, useEffect, useCallback, useRef } from "react";
import { QRCodeSVG } from "qrcode.react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Spinner } from "@heroui/spinner";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import toast from 'react-hot-toast';

import { getPackagePlanList, purchasePackage, getUserPackageInfo, redeemPackageCode, createRechargeOrder, cancelUnrecoverable, getRechargeOrderStatus } from "@/api";
import { getCachedConfigs } from "@/config/site";
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { formatWalletOrderReceipt, type WalletOrderReceipt } from '@/api/wallet-requests';
import { effectivePackageType, isDurationType, packageTypeLabel, packageDurationLabel } from "@/utils/package-type";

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
  alipayf2f: '支付宝当面付',
  wechatnative: '微信支付'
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

// 类型：月付 / 日付带上时长，如「月付（3 个月）」；不限时流量包只显示类型
const planTypeLabel = (plan: PackagePlanItem) => {
  const type = effectivePackageType(plan.type, plan.durationDays);
  const label = packageTypeLabel(type, plan.durationDays);
  return isDurationType(type) ? `${label}（${packageDurationLabel(type, plan.durationDays)}）` : label;
};

const TagIcon = () => (
  <TagsOutlined className="w-4 h-4 text-default-600 flex-shrink-0" />
);

export default function ShopPage() {
  const [session] = useState(getToken);
  const [loading, setLoading] = useState(true);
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

  const loadData = useCallback(async (showLoading = true) => {
    if (showLoading) setLoading(true);
    try {
      const [plansRes, userRes, configs] = await Promise.all([
        getPackagePlanList(),
        getUserPackageInfo(),
        getCachedConfigs(true)
      ]);

      if (plansRes.code === 0) {
        setPlans(plansRes.data || []);
      } else {
        toast.error(plansRes.msg || '获取套餐失败');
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
      toast.error('加载数据失败');
    } finally {
      if (showLoading) setLoading(false);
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
        if (!manual) toast.success('充值成功');
        void loadData(false);
      } else if (res.code === 0 && res.data?.orderStatus === 2) {
        activeQrPayment.current = null;
        setQrPay(null);
        toast('充值订单已取消');
      } else if (manual) {
        if (res.code === 0) toast('尚未收到付款，请完成支付后再试');
        else toast.error(res.msg || '查询充值状态失败，请重试');
      }
    } catch {
      if (manual && activeQrPayment.current === payment) toast.error('查询充值状态失败，请重试');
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
      toast.error('请输入有效的充值金额');
      return;
    }
    if (amount > 99_999_999.99) {
      toast.error('充值金额不能超过 99999999.99 元');
      return;
    }
    if (amount < minRechargeAmount) {
      toast.error(`充值金额不能低于最小充值金额 ${minRechargeAmount} 元`);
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
          toast.error(cancelled.msg || '取消订单失败');
          return;
        }
        if (cancelled.data?.orderStatus !== 2) {
          toast('订单状态已变化，请查看订单');
          void loadData(false);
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
        toast.success('该充值订单已支付');
        void loadData(false);
      } else if (res.code === 409 && res.data?.unrecoverableOrderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.unrecoverableOrderNo, needsCancellation: true });
      } else if (res.code === 409 && res.data?.cancelledOrderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.cancelledOrderNo });
      } else if (res.code === 0 && res.data?.orderStatus === 2 && res.data?.orderNo) {
        setReplacementCheckout({ channel, amount, cancelledOrderNo: res.data.orderNo });
      } else {
        toast.error(res.msg || '创建充值订单失败');
      }
    } catch (error) {
      toast.error('创建充值订单失败');
    } finally {
      rechargeBusy.current = false;
      if (mounted.current) setRechargeLoadingKey(null);
    }
  };

  const handleRedeem = async (code: string, previousOrderNo?: string) => {
    if (!code) {
      toast.error('请输入兑换码');
      return;
    }
    setRedeemLoading(true);
    try {
      const res = await redeemPackageCode(code, previousOrderNo, session);
      if (res.code === 409 && res.data?.previousOrderNo) {
        setRepeatRedemption({ code, receipt: res.data });
      } else if (res.code === 0 && res.data?.pending) {
        toast(res.msg || '订单处理中，请稍后查看');
        setRedeemInput('');
        loadData();
      } else if (res.code === 0) {
        if (res.data?.type === 'balance') {
          toast.success(`兑换成功，已到账 ${res.data.amount} 元`);
        } else {
          toast.success('兑换成功');
        }
        setRedeemInput('');
        loadData();
      } else {
        toast.error(res.msg || '兑换失败');
      }
    } catch (error) {
      toast.error('兑换失败');
    } finally {
      setRedeemLoading(false);
    }
  };

  const selectPlan = (plan: PackagePlanItem) => {
    if (!currentPackage || (currentPackage.packageId === plan.id && !currentPackage.renewalState)) {
      toast.error('未能取得当前套餐周期，请刷新后确认');
      return;
    }
    setPlanToPurchase({ ...plan, renewalState: currentPackage.packageId === plan.id ? currentPackage.renewalState : undefined });
  };

  const confirmPurchase = async () => {
    if (!planToPurchase) return;

    setPurchaseLoading(true);
    try {
      const res = await purchasePackage(planToPurchase.id, undefined, planToPurchase.renewalState,
        planToPurchase.receipt?.previousOrderNo, session);
      if (res.code === 409 && res.data?.previousOrderNo) {
        setPlanToPurchase({ ...planToPurchase, receipt: res.data });
      } else if (res.code === 0 && res.data?.pending) {
        // 订单已提交但还在队列里处理，不能当作购买成功
        setPlanToPurchase(null);
        toast(res.msg || '订单处理中，请稍后查看');
        loadData();
      } else if (res.code === 0) {
        setPlanToPurchase(null);
        setPurchasedPlanName(planToPurchase.name);
        setSuccessModalOpen(true);
        loadData();
      } else {
        toast.error(res.msg || '购买失败');
        if (res.code === 409) {
          setPlanToPurchase(null);
          loadData();
        }
      }
    } catch (error) {
      toast.error('购买失败');
    } finally {
      setPurchaseLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="flex items-center justify-center h-64">
        <div className="flex items-center gap-3">
          <Spinner size="sm" />
          <span className="text-default-600">正在加载...</span>
        </div>
      </div>
    );
  }

  return (
    <div className="management-page px-4 py-5 lg:pt-[13px]! lg:pr-2.5! lg:pl-4!">
      <Card className="management-table-card mb-3.5">
        <CardHeader className="px-6 py-4 border-b border-default-100"><h1 className="text-base font-semibold text-foreground">我的钱包</h1></CardHeader>
        <CardBody className="p-6 gap-6 lg:gap-9">
          <p className="pt-2 lg:pt-4 text-xl font-semibold text-foreground">钱包余额: {Number(walletBalance)} 元</p>

          <div className="rounded-lg border-1 border-default-200">
            <div className="flex h-14 items-center px-6 border-b border-default-200">
              <h2 className="text-base font-semibold text-foreground">钱包充值</h2>
            </div>
            <div className="p-6">
              <div className="inline-flex h-8 max-w-full items-stretch overflow-hidden rounded-md border-1 border-default-300 text-sm">
                <label htmlFor="recharge-amount" className="flex items-center whitespace-nowrap border-r-1 border-default-300 bg-default-100 px-2.75 text-foreground">充值金额</label>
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
              <p className="mt-4 text-base font-semibold text-foreground">最小充值金额: {minRechargeAmount} 元</p>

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
                  <p className="text-center text-sm text-foreground">站点未配置任何支付方式!</p>
                </div>
              )}
            </div>
          </div>
        </CardBody>
      </Card>

      <Card className="management-table-card mb-3.5">
        <CardHeader className="h-14 px-6 py-0 border-b border-default-100"><h2 className="text-base font-semibold text-foreground">购买套餐</h2></CardHeader>
        <CardBody className="p-6">
          {plans.length > 0 ? (
            <div className="flex flex-wrap gap-4">
              {plans.map((plan) => (
                <Card key={plan.id} className="w-full sm:w-[190px] shrink-0 rounded-lg border border-default-200 bg-transparent shadow-none">
                  <CardHeader className="border-b border-default-200 px-3 py-2">
                    <h3 className="text-sm font-semibold text-foreground">{plan.name}</h3>
                  </CardHeader>
                  <CardBody className="p-3">
                    {plan.description?.trim() && (
                      <p className="mb-2 whitespace-pre-line [overflow-wrap:anywhere] text-sm text-default-600">{plan.description}</p>
                    )}
                    <div className="space-y-1.5 mb-3">
                      <div className="flex items-center gap-1.5">
                        <span className="text-tiny text-default-500">类型</span>
                        <span className="text-tiny font-medium text-foreground">{planTypeLabel(plan)}</span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <span className="text-tiny text-default-500">最大规则数</span>
                        <span className="text-tiny font-medium text-foreground">{plan.maxRules > 0 ? plan.maxRules : '不限'}</span>
                      </div>
                      <div className="flex items-center gap-1.5">
                        <span className="text-tiny text-default-500">流量</span>
                        <span className="text-tiny font-medium text-foreground">{plan.traffic > 0 ? `${plan.traffic.toFixed(2)} GiB` : '不限流量'}</span>
                      </div>
                    </div>
                    <Button size="sm" radius="sm" variant="bordered" className="mt-auto w-full"
                      onPress={() => selectPlan(plan)}>
                      {plan.price > 0 ? `点击购买 （${plan.price} 元）` : '免费领取'}
                    </Button>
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
        <CardHeader className="h-14 px-6 py-0 border-b border-default-100"><h2 className="text-base font-semibold text-foreground">兑换套餐</h2></CardHeader>
        <CardBody className="p-6">
          <p className="mb-4 text-sm text-default-600">如果您有兑换码，则可以免费或低价购买对应的套餐。</p>
          <div className="dialog-form flex items-end gap-2">
            <Input
              size="sm"
              autoComplete="off"
              aria-label="兑换码"
              placeholder="兑换码"
              value={redeemInput}
              onChange={(e) => setRedeemInput(e.target.value)}
              variant="bordered"
              startContent={<TagIcon />}
              className="min-w-0 max-w-[196px] flex-1"
            />
            <Button size="sm" color="primary" radius="sm" className="dialog-btn" onPress={() => handleRedeem(redeemInput.trim())} isLoading={redeemLoading}>兑换</Button>
          </div>
        </CardBody>
      </Card>

      <ConfirmDialog
        isOpen={replacementCheckout !== null}
        onOpenChange={(open) => { if (!open) setReplacementCheckout(null); }}
        title="确认另开充值订单"
        message={replacementCheckout && `订单 ${replacementCheckout.cancelledOrderNo} ${replacementCheckout.needsCancellation ? "缺少付款链接，确认后将在面板取消" : "已在面板取消"}，原链接仍可能付款。如果已经付款，请先查看订单，避免再付一笔。`}
        confirmText="另开一笔"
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
        title="确认再次兑换"
        message={repeatRedemption && formatWalletOrderReceipt(repeatRedemption.receipt)}
        confirmText="再次兑换"
        onConfirm={() => {
          if (!repeatRedemption) return;
          setRepeatRedemption(null);
          void handleRedeem(repeatRedemption.code, repeatRedemption.receipt.previousOrderNo);
        }}
        loading={redeemLoading}
      />

      <ConfirmDialog
        isOpen={planToPurchase !== null}
        onOpenChange={(open) => { if (!open) setPlanToPurchase(null); }}
        title="确认购买套餐"
        message={planToPurchase && (
          <>
            {planToPurchase.receipt && <p>{formatWalletOrderReceipt(planToPurchase.receipt)}</p>}
            <p>{planToPurchase.price > 0
              ? `将从钱包余额扣除 ${planToPurchase.price} 元购买「${planToPurchase.name}」。`
              : `确认后即可免费领取「${planToPurchase.name}」。`}</p>
            {planToPurchase.description?.trim() && (
              <p className="max-h-[30vh] overflow-y-auto whitespace-pre-line [overflow-wrap:anywhere]">{planToPurchase.description}</p>
            )}
            <p className="text-warning">购买后将覆盖当前套餐。</p>
          </>
        )}
        confirmText={planToPurchase?.receipt ? '另购一笔' : undefined}
        onConfirm={confirmPurchase}
        loading={purchaseLoading}
      />

      <Modal isOpen={qrPay !== null} onOpenChange={(open) => {
        if (!open) {
          activeQrPayment.current = null;
          setQrPay(null);
        }
      }}
        size="sm" placement="center" backdrop="opaque" scrollBehavior="inside" isDismissable={false} hideCloseButton
        classNames={{ base: "max-w-[416px]", backdrop: "bg-black/50" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>{qrPaid ? '充值成功' : qrPay?.wechat ? '微信扫码支付' : '支付宝扫码支付'}</ModalHeader>
              <ModalBody className="items-center gap-3">
                {qrPaid ? (
                  <p className="text-small text-default-600">已到账，当前余额 {Number(walletBalance)} 元</p>
                ) : qrPay && (
                  <>
                    <p className="text-base font-semibold text-foreground">应付 {qrPay.payAmount.toFixed(2)} 元</p>
                    <div className="rounded-medium bg-white p-3">
                      <QRCodeSVG value={qrPay.code} size={200} marginSize={0} />
                    </div>
                    <p className="text-small text-default-500 text-center">
                      {qrPay.wechat
                        ? '请使用微信扫码付款，付款后页面会自动更新。手机上可截图后在微信中识别二维码'
                        : '请使用支付宝扫码付款，付款后页面会自动更新'}
                    </p>
                    {!qrPay.wechat && (
                      <Button as="a" href={qrPay.code} size="sm" variant="bordered" className="dialog-btn sm:hidden">打开支付宝付款</Button>
                    )}
                  </>
                )}
              </ModalBody>
              <ModalFooter>
                {!qrPaid && qrPay && (
                  <Button size="sm" variant="bordered" className="dialog-btn"
                    onPress={() => checkQrPayment(qrPay, true)}>我已支付</Button>
                )}
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>{qrPaid ? '知道了' : '关闭'}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <Modal isOpen={successModalOpen} onOpenChange={setSuccessModalOpen} size="sm" placement="center" backdrop="opaque"
        scrollBehavior="inside" hideCloseButton classNames={{ base: "max-w-[416px]", backdrop: "bg-black/50" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>购买成功</ModalHeader>
              <ModalBody className="py-2.5">
                <p className="break-words text-sm leading-[22px] text-foreground">已购买「{purchasedPlanName}」。</p>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>知道了</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
