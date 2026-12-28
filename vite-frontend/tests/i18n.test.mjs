import assert from "node:assert/strict";
import test from "node:test";
import english from "../src/i18n/en.json" with { type: "json" };
import simplified from "../src/i18n/zh-CN.json" with { type: "json" };
import traditional from "../src/i18n/zh-TW.json" with { type: "json" };

test("translations preserve all interpolation slots", () => {
  const slots = text => (text.match(/\{\d+\}/g) ?? []).sort();
  for (const catalog of [english, simplified, traditional]) {
    for (const [source, translation] of Object.entries(catalog)) {
      assert.ok(translation.trim(), source);
      assert.deepEqual(slots(translation), slots(source), source);
    }
  }
});

function mockBrowser(t, browser) {
  const data = new Map();
  let reloads = 0;
  for (const [key, value] of Object.entries({
    localStorage: {
      getItem: key => data.get(key) ?? null,
      setItem: (key, value) => data.set(key, value),
      clear: () => data.clear(),
    },
    window: { navigator: browser, location: { reload: () => reloads++ } },
    document: { documentElement: {} },
  })) {
    const original = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => original ? Object.defineProperty(globalThis, key, original) : delete globalThis[key]);
  }
  return { data, reloadCount: () => reloads };
}

test("browser preferences use the first supported language unless manually overridden", async t => {
  const browser = { language: "en-GB", languages: [] };
  const { data } = mockBrowser(t, browser);
  const cases = [
    [[], "en"], [["fr", "en-US", "zh-TW"], "en"], [["ja"], "zh-CN"],
    [["zh-CN"], "zh-CN"], [["zh-SG"], "zh-CN"], [["zh-Hans-HK"], "zh-CN"],
    [["zh-Hant-CN"], "zh-TW"], [["zh-TW"], "zh-TW"], [["zh-MO"], "zh-TW"],
    [["bad_tag", "zh-HK", "en"], "zh-TW"],
  ];
  for (const [index, [preferences, expected]] of cases.entries()) {
    browser.languages = preferences;
    const { locale } = await import(`../src/i18n/index.ts?browser=${index}`);
    assert.equal(locale, expected, preferences.join(","));
    assert.equal(data.size, 0);
  }
  const { changeLanguage } = await import("../src/i18n/index.ts?select");
  changeLanguage("zh-TW");
  browser.languages = ["en-US"];
  assert.equal((await import("../src/i18n/index.ts?manual")).locale, "zh-TW");
});

test("language selection survives logout and preserves user content", async t => {
  const { data, reloadCount } = mockBrowser(t, { languages: ["zh-CN"] });
  const { changeLanguage, locale, LANGUAGE_KEY } = await import("../src/i18n/index.ts");
  assert.equal(locale, "zh-CN");
  changeLanguage("zh-CN");
  changeLanguage("constructor");
  assert.equal(reloadCount(), 0);
  changeLanguage("en");
  assert.equal(reloadCount(), 1);
  data.set("token", "test");
  const { safeLogout } = await import("../src/utils/logout.ts");
  safeLogout();
  assert.equal(data.has("token"), false);
  assert.equal(data.get(LANGUAGE_KEY), "en");
  const en = await import("../src/i18n/index.ts?en");
  assert.equal(document.documentElement.lang, "en");
  assert.equal(en.tr("转发规则"), "Forwarding rules");
  assert.equal(en.tr("你确定要删除用户 {0} 对隧道 {1} 的权限吗？", "$&", "香港入口"),
    "Revoke access to tunnel 香港入口 for user $&?");
  assert.equal(en.tr("Unknown server message"), "Unknown server message");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?tw");
  assert.equal(document.documentElement.lang, "zh-TW");
  assert.equal(tw.tr("转发规则"), "轉發規則");
});
