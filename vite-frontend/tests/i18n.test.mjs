import assert from "node:assert/strict";
import test from "node:test";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { join } from "node:path";
import english from "../src/i18n/en.json" with { type: "json" };
import simplified from "../src/i18n/zh-CN.json" with { type: "json" };
import traditional from "../src/i18n/zh-TW.json" with { type: "json" };

test("translations preserve all interpolation slots", () => {
  const slots = text => (text.match(/\{\w+\}/g) ?? []).sort();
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

test("server messages keep user-supplied names and template variables intact", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?server-en");
  assert.equal(en.tr("钱包余额不足"), "Insufficient wallet balance");
  assert.equal(en.tr("第 12 行的代码超过 100 个字符"), "Code on line 12 exceeds 100 characters");
  assert.equal(en.tr("转发「$& 香港 {0}」的出口没有可用端口"), "No exit ports available for “$& 香港 {0}”");
  assert.equal(en.tr("设备「{name}」已离线"), "Device “{name}” is offline");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?server-tw");
  assert.equal(tw.tr("钱包余额不足"), "錢包餘額不足");
  assert.equal(tw.tr("无权限使用设备组：上海"), "沒有權限使用設備組：上海");
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?server-cn");
  assert.equal(cn.tr("第 12 行的代码超过 100 个字符"), "第 12 行的代码超过 100 个字符");
});

const javaRoot = fileURLToPath(new URL("../../springboot-backend/src/main/java/", import.meta.url));
test("literal backend response messages have English and Traditional Chinese entries", {
  skip: !existsSync(javaRoot) && "Backend sources unavailable in frontend-only checkout",
}, () => {
  const missing = new Set();
  for (const file of readdirSync(javaRoot, { recursive: true })) {
    if (!file.endsWith(".java")) continue;
    const source = readFileSync(join(javaRoot, file), "utf8");
    const calls = /(?:R\.err\((?:[\dA-Z_]+,\s*)?|\.setMsg\(|okWithMsg\(|pendingSync\()"([^"\n]*\p{Script=Han}[^"\n]*)"\)/gu;
    const constants = /String (?:ERROR_|ERR_)\w+\s*=\s*"([^"\n]*\p{Script=Han}[^"\n]*)"/gu;
    const patterns = [calls, constants, /new (?:ReadOnlyException|UnauthorizedException)\("([^"\n]*\p{Script=Han}[^"\n]*)"\)/gu];
    if (file.endsWith("ServiceImpl.java")) patterns.push(/return "([^"\n]*\p{Script=Han}[^"\n]*)";/gu);
    if (file.endsWith("ForwardServiceImpl.java")) {
      patterns.push(/\.error\("([^"\n]*\p{Script=Han}[^"\n]*)"\)/gu, /return [^;\n]+\? "([^"\n]*\p{Script=Han}[^"\n]*)" : null;/gu);
    }
    for (const [, name, value] of source.matchAll(/String ([A-Z_]+)\s*=\s*"([^"\n]*\p{Script=Han}[^"\n]*)"/gu)) {
      if (new RegExp("R\\.err\\((?:[A-Z_0-9]+,\\s*)?" + name + "\\)").test(source)
          && (!english[value] || !traditional[value])) missing.add(value);
    }
    for (const [call] of source.matchAll(/R\.err\([^;\n]+\?[^;\n]+\);/g)) {
      for (const [, value] of call.matchAll(/"([^"\n]*\p{Script=Han}[^"\n]*)"/gu)) {
        if (!english[value] || !traditional[value]) missing.add(value);
      }
    }
    if (file.includes("/common/dto/")) patterns.push(/message\s*=\s*"([^"\n]*\p{Script=Han}[^"\n]*)"/gu);
    if (file.endsWith("TcpPingDiagnosisUtil.java")) patterns.push(/\.setMessage\("([^"]+)"\)/g);
    for (const pattern of patterns) {
      for (const [, message] of source.matchAll(pattern)) {
        const key = message.replace("%d", "{0}");
        if (!english[key] || !traditional[key]) missing.add(key);
      }
    }
  }
  assert.deepEqual([...missing], []);
});

test("literal UI translation keys have English entries", async () => {
  const { default: ts } = await import("typescript");
  const root = fileURLToPath(new URL("../src/", import.meta.url));
  const missing = new Set();
  function visit(node) {
    if (ts.isCallExpression(node) && ts.isIdentifier(node.expression) && node.expression.text === "tr") {
      const source = node.arguments[0];
      if (source && ts.isStringLiteralLike(source) && !Object.hasOwn(english, source.text)) {
        missing.add(source.text);
      }
    }
    ts.forEachChild(node, visit);
  }
  for (const file of readdirSync(root, { recursive: true })) {
    if (!/\.tsx?$/.test(file)) continue;
    visit(ts.createSourceFile(file, readFileSync(join(root, file), "utf8"), ts.ScriptTarget.Latest));
  }
  assert.deepEqual([...missing], []);
});

test("validation, dynamic errors, notification previews and ping statistics use the selected language", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?diagnostics");
  const { formatIcmpPing } = await import("../src/utils/icmp-ping.ts");
  const { formatTcpPing } = await import("../src/utils/tcp-ping.ts");
  assert.equal(en.tr("限速规则名称不能为空"), "Speed limit rule name is required");
  assert.equal(en.tr("充值金额不能低于最小充值金额 10.50 元"), "Minimum top-up is CNY 10.50");
  assert.equal(en.tr("已重置 4 台设备，1 台设备重置失败"), "Devices reset: 4. Failed: 1.");
  assert.equal(en.tr("节点未返回有效的 TCP 诊断结果"), "Node returned an invalid TCP diagnostic result");
  assert.equal(en.translateIn("zh-TW", "设备「{name}」已离线"), "設備「{name}」已離線");
  assert.match(en.tr("第 2 跳「$& 香港 {0}」不是出口设备组，链式出口的每一跳都必须是出口设备组"), /^Hop 2 “\$& 香港 \{0\}”/);
  en.changeLanguage("zh-TW");
  const { tr } = await import("../src/i18n/index.ts?diagnostics-tw");
  assert.equal(tr("已重置 4 台设备，1 台设备重置失败"), "已重設 4 台設備，1 台設備重設失敗");
  assert.equal(tr("限速规则名称不能为空"), "限速規則名稱不能為空");
  const tcp = formatTcpPing("::1", 80, [{ seq: 1, success: false, error: "节点无响应" }], tr);
  assert.match(tcp[1].text, /\[::1\]:80.*節點無回應/);
  assert.match(tcp.at(-1).text, /失敗率 100.0%/);
  const ping = formatIcmpPing("PING masked: 56 data bytes\n2 packets transmitted, 1 received, 50% packet loss", tr);
  assert.match(ping, /發出 2 個封包，收到 1 個封包，封包遺失率 50.0%/);
});

test("Telegram template previews match backend defaults in all three languages", {
  skip: !existsSync(javaRoot) && "Backend sources unavailable in frontend-only checkout",
}, () => {
  const utils = join(javaRoot, "com/admin/common/utils");
  const backend = readFileSync(join(utils, "NotificationUtil.java"), "utf8");
  const translations = readFileSync(join(utils, "TelegramLanguage.java"), "utf8");
  const page = readFileSync(new URL("../src/pages/pushnotification.tsx", import.meta.url), "utf8");
  const defaults = [...backend.matchAll(/DEFAULT_TPL_\w+ = ("[^"]+");/g)];
  assert.equal(defaults.length, 7);
  for (const [, literal] of defaults) {
    const key = JSON.parse(literal);
    assert.ok(page.includes("defaultValue: '" + literal.slice(1, -1) + "'"), key);
    assert.ok(traditional[key] && english[key], key);
    const pair = [traditional[key], english[key]].map(value => JSON.stringify(value)).join(", ");
    assert.ok(translations.includes(`Map.entry(${literal}, new Translation(${pair}))`), key);
  }
});

test("business errors and forwarding details preserve dynamic values", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?business");
  assert.equal(en.tr("请求编号已用于其他订单"), "This request ID is already in use by another order.");
  assert.equal(en.tr("当前账号已到期"), "This account has expired.");
  assert.equal(en.tr("入口设备组「香港 $&」不允许使用出口设备组「{0}」"), "Entry group “香港 $&” cannot use exit group “{0}”.");
  assert.equal(en.tr("链式出口第 2 跳：节点不存在"), "Chained exit hop 2: Node not found");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?business-tw");
  assert.equal(tw.tr("设备组「Taipei」不能作为入口使用"), "設備組「Taipei」不能作為入口");
  assert.equal(tw.tr("链式出口第 2 跳的端口已满，无法分配新端口"), "鏈式出口第 2 跳的連接埠已滿，無法分配新連接埠");
  assert.equal(tw.tr("记录已存在"), "紀錄已存在");
});

test("tunnel success data, dashboard labels and list separators follow the selected language", async t => {
  mockBrowser(t, { languages: ["en"] });
  const { formatRechargeTrendLabel } = await import("../src/utils/time.ts");
  const en = await import("../src/i18n/index.ts?labels-en");
  assert.equal(en.tr("隧道更新成功"), "Tunnel updated");
  assert.equal(en.tr("隧道已保存，3 条转发已加入同步队列"), "Tunnel saved. Forwarding rules queued for sync: 3.");
  assert.equal(en.tr("用户{0}", 42), "User 42");
  assert.equal(en.tr("节点#{0}", 3), "Node #3");
  assert.equal(en.tr("未知节点"), "Unknown node");
  assert.equal(en.tr("未知套餐"), "Unknown plan");
  assert.equal(en.tr("{0}（#{1}）", "香港、台北", 4), "香港、台北 (#4)");
  assert.equal(en.tr("、"), ", ");
  assert.equal(formatRechargeTrendLabel("12月", "en"), "December");
  assert.equal(formatRechargeTrendLabel("12/28", "en"), "12/28");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?labels-tw");
  assert.equal(tw.tr("隧道已保存，3 条转发已加入同步队列"), "隧道已儲存，3 條轉發規則已加入同步佇列");
  assert.equal(tw.tr("未知节点"), "未知節點");
  assert.equal(tw.tr("商户 UUID"), "商戶 UUID");
  assert.equal(tw.tr("支付 API 密钥"), "付款 API 金鑰");
  assert.equal(tw.tr("、"), "、");
  assert.equal(formatRechargeTrendLabel("12月", "zh-TW"), "12月");
});
