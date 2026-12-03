const paymentLabels = new Map([
  ['alipay', '支付宝'],
  ['wxpay', '微信支付'],
  ['qqpay', 'QQ钱包'],
  ['usdt', 'USDT'],
]);

export interface OrderSummary {
  type: string;
  info: string;
  displayName?: string | null;
  payType?: string | null;
  redeemCode?: string | null;
}

export function getOrderName(order: OrderSummary): string {
  if (order.displayName) return order.displayName;

  if (order.type === 'package') {
    const name = order.info.replace(/^购买套餐：/, '').trim();
    const suffix = `（使用兑换码 ${order.redeemCode}）`;
    return order.redeemCode && name.endsWith(suffix) ? name.slice(0, -suffix.length) : name;
  }

  if (order.type === 'recharge') {
    const summary = order.info.match(/^钱包充值（([\s\S]*)）$/)?.[1];
    if (!summary) return order.info;

    // 旧摘要由渠道名称、付款方式、实付金额、账单金额依次拼成，从末尾逐项还原。
    let name = summary.replace(/，账单 \d+(?:\.\d+)? [^，\s]+$/, '')
      .replace(/，实付 \d+(?:\.\d+)? 元$/, '');
    const methods = order.payType
      ? [order.payType, paymentLabels.get(order.payType)]
      : order.payType === undefined ? [...paymentLabels.values()] : [];
    for (const method of methods) {
      const suffix = ` · ${method}`;
      if (method && name.endsWith(suffix)) {
        name = name.slice(0, -suffix.length);
        break;
      }
    }
    return name.trim() || order.info;
  }

  return order.info;
}
