import assert from "node:assert/strict";
import test from "node:test";

test("translate only generated order information", async t => {
  const original = Object.getOwnPropertyDescriptor(globalThis, "window");
  Object.defineProperty(globalThis, "window", { configurable: true, value: { navigator: { languages: ["en"] } } });
  t.after(() => original ? Object.defineProperty(globalThis, "window", original) : delete globalThis.window);
  const { getOrderName, getInviteInfo } = await import("../src/utils/order-name.ts");
  const info = "充值订单 ORD-0001，返佣比例 7.50%";
  const commission = { type: "invite_commission", displayName: "邀请返佣", info };
  assert.equal(getOrderName(commission), "Referral commission");
  assert.equal(getInviteInfo(commission), "Top-up order ORD-0001, commission rate 7.50%");
  assert.equal(getInviteInfo({ type: "invite_manual", info }), info);
  const summary = "兑换码充值余额（20.00 元）";
  assert.equal(getOrderName({ type: "redeem_balance", info: summary }), "Wallet top-up by redemption code (CNY 20.00)");
  assert.equal(getOrderName({ type: "wallet_manual", info: summary }), summary);
  assert.equal(getOrderName({ type: "package", displayName: "邀请返佣", info }), "邀请返佣");
  assert.equal(getOrderName({ type: "recharge", info: "钱包充值（香港 · 支付宝）" }), "香港");
});

test("missing order summaries stay empty and preserve explicit display names", async () => {
  const { getOrderName, getInviteInfo } = await import("../src/utils/order-name.ts");
  for (const info of [null, undefined, ""]) {
    for (const type of ["package", "recharge", "redeem_balance", "invite_commission", "wallet_manual"]) {
      assert.equal(getOrderName({ type, info }), "");
    }
    assert.equal(getInviteInfo({ type: "invite_manual", info }), "");
    assert.equal(getInviteInfo({ type: "invite_commission", info }), "");
    assert.equal(getOrderName({ type: "package", displayName: "Plan A", info }), "Plan A");
  }
});
