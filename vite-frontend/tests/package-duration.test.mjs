import assert from "node:assert/strict";
import test from "node:test";

test("English plan durations and form suffixes agree at one and multiple units", async t => {
  globalThis.window = { navigator: { languages: ["en"] } };
  t.after(() => { delete globalThis.window; });
  const { packageDurationLabel, packageDurationUnit } = await import("../src/utils/package-type.ts");
  const { tr } = await import("../src/i18n/index.ts");
  for (const [type, unit] of [["daily", "day"], ["weekly", "week"], ["monthly", "month"], ["yearly", "year"]]) {
    assert.equal(packageDurationLabel(type, 1), "1 " + unit);
    assert.equal(packageDurationLabel(type, 2), "2 " + unit + "s");
    assert.equal(packageDurationUnit(type, 1), unit);
    assert.equal(packageDurationUnit(type, 2), unit + "s");
  }
  assert.equal(packageDurationLabel("semiannual", 1), "6 months");
  assert.equal(packageDurationUnit("semiannual", 1), "× 6 months");
  assert.equal(tr("{0}月付", 1), "1 month");
  assert.equal(tr("{0}天后过期", 1), "Expires in 1 day");
  assert.equal(tr("{0}天后重置", 2), "Resets in 2 days");
});

test("storefront uses duration units for timed plans and retains traffic pack names", async t => {
  globalThis.window = { navigator: { languages: ["en"] } };
  t.after(() => { delete globalThis.window; });
  const { shopPlanLabel } = await import("../src/utils/package-type.ts");
  for (const [type, count, expected] of [
    ["daily", 1, "1 day"], ["weekly", 2, "2 weeks"], ["monthly", 3, "3 months"],
    ["semiannual", 1, "6 months"], ["semiannual", 2, "12 months"], ["yearly", 2, "2 years"],
    ["normal", 30, "30 days"], ["traffic", 0, "Non-expiring pack"],
    ["traffic_stack", 0, "Stackable non-expiring pack"],
  ]) {
    assert.equal(shopPlanLabel(type, count), expected);
  }
});
