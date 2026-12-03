export function getOrderName(order: { type: string; info: string }): string {
  if (order.type === 'package') {
    return order.info
      .replace(/^购买套餐：/, '')
      .replace(/（使用兑换码[\s\S]*$/, '')
      .trim();
  }

  if (order.type === 'recharge') {
    return order.info.match(/^钱包充值（([^，·）]+)/)?.[1]?.trim() || order.info;
  }

  return order.info;
}
