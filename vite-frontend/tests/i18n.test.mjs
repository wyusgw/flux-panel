import assert from "node:assert/strict";
import test from "node:test";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { join } from "node:path";
import singular from "../src/i18n/en-singular.json" with { type: "json" };
import english from "../src/i18n/en.json" with { type: "json" };
import simplified from "../src/i18n/zh-CN.json" with { type: "json" };
import traditional from "../src/i18n/zh-TW.json" with { type: "json" };

test("translations preserve all interpolation slots", () => {
  const slots = text => (text.match(/\{\w+\}/g) ?? []).sort();
  for (const catalog of [english, singular, simplified, traditional]) {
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
  assert.match(formatIcmpPing("PING masked: 56 data bytes\n10 packets transmitted, 1 packets received, 90% packets loss", en.tr),
    /10 packets transmitted, 1 received, 90.0% packet loss$/);
  assert.match(formatIcmpPing("PING masked: 56 data bytes\n1 packet transmitted, 1 packet received, 0% packet loss", en.tr),
    /1 packet transmitted, 1 received, 0.0% packet loss$/);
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

async function checkServerMessages(t, messages, detail) {
  mockBrowser(t, { languages: ["en"] });
  for (const locale of ["en", "zh-TW"]) {
    const i18n = await import(`../src/i18n/index.ts?errors=${messages.size}-${locale}`);
    assert.equal(i18n.locale, locale);
    for (const message of messages) {
      const translated = i18n.tr(message);
      assert.notEqual(translated, message, message);
      if (detail && message.endsWith(detail)) assert.ok(translated.endsWith(detail), translated);
    }
    i18n.changeLanguage("zh-TW");
  }
}

test("gateway errors and blocked addresses follow the backend formats", {
  skip: !existsSync(javaRoot) && "Backend sources unavailable in frontend-only checkout",
}, async t => {
  const utils = join(javaRoot, "com/admin/common/utils");
  const gateway = readFileSync(join(utils, "PaymentGatewayUtil.java"), "utf8");
  const policy = readFileSync(join(utils, "ForwardTargetPolicy.java"), "utf8");
  const detail = "2001:db8::1";
  const messages = new Set();
  for (const [, text, dynamic] of gateway.matchAll(/throw new GatewayException\("([^"]+)"(\s*\+)?/g)) {
    messages.add(text + (dynamic ? detail : ""));
  }
  assert.ok(messages.size >= 9);
  for (const [, prefix] of policy.matchAll(/BLOCKED_\w+ = "([^"]+)"/g)) {
    messages.add(prefix + detail);
    messages.add(prefix.replace("不能转发到", "不能诊断") + detail);
  }
  assert.ok(messages.size >= 16);
  await checkServerMessages(t, messages, detail);
});

const reporter = fileURLToPath(new URL("../../fluxnode/x/socket/websocket_reporter.go", import.meta.url));
test("node diagnostic errors retain command and DNS details", {
  skip: !existsSync(reporter) && "Node sources unavailable in frontend-only checkout",
}, async t => {
  const source = readFileSync(reporter, "utf8");
  const diagnosis = source.slice(source.indexOf("func (w *WebSocketReporter) handleTcpPing("), source.indexOf("func isValidHostname("));
  const detail = "lookup example.test: timeout";
  const messages = new Set();
  for (const line of diagnosis.split("\n")) {
    if (line.includes("fmt.Printf") || line.trimStart().startsWith("//")) continue;
    for (const [, text] of line.matchAll(/"([^"]*\p{Script=Han}[^"]*)"/gu)) {
      messages.add(text.replace("%v", detail));
    }
  }
  assert.ok(messages.size >= 22);
  await checkServerMessages(t, messages, detail);
});

test("gateway details and cleanup names are preserved across languages", async t => {
  mockBrowser(t, { languages: ["en"] });
  const { formatCleanupFailures } = await import("../src/utils/cleanup.ts");
  const en = await import("../src/i18n/index.ts?cleanup-en");
  const detail = "支付失败：$&\ncode={0}";
  const summary = {
    deleted: 0,
    failures: ["legacy"],
    failureDetails: [
      { name: "Alice：香港", deviceName: "台北：{0}", reason: "设备组删除失败" },
      { name: "Rule：1", reason: null },
    ],
  };
  assert.equal(en.tr("支付网关下单失败：未知错误"), "Could not create the order at the payment gateway: Unknown error");
  assert.equal(en.tr("支付宝下单失败：" + detail), "Could not create the Alipay order: " + detail);
  assert.deepEqual(formatCleanupFailures(summary, en.tr), [
    "Device 台北：{0} owned by Alice：香港: Failed to delete device group",
    "Rule：1: Unknown error",
  ]);
  assert.deepEqual(formatCleanupFailures({ deleted: 0, failures: ["Alice：设备组删除失败", "Bob：" + detail] }, en.tr),
    ["Alice: Failed to delete device group", "Bob：" + detail]);
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?cleanup-tw");
  assert.equal(tw.tr("支付宝下单失败：" + detail), "支付寶建立訂單失敗：" + detail);
  assert.deepEqual(formatCleanupFailures(summary, tw.tr), ["Alice：香港 的設備 台北：{0}：設備組刪除失敗", "Rule：1：未知錯誤"]);
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?cleanup-cn");
  assert.equal(cn.tr("支付宝下单失败：" + detail), "支付宝下单失败：" + detail);
  assert.equal(formatCleanupFailures(summary, cn.tr)[0], "Alice：香港 的设备 台北：{0}：设备组删除失败");
});

test("login, node, payment and named chain errors follow the selected language", async t => {
  mockBrowser(t, { languages: ["en"] });
  const name = "東京 $& {1}";
  const group = "台北：{0}";
  const host = "https://[2001:db8::1]:443";
  const chain = `链式出口「${name}」`;
  const hop = `${chain}第 2 跳`;
  const cases = [
    ["尝试次数过多，请 15 分钟后再试", "15"],
    ["请填写服务器 IP 或域名", "IP"],
    ["服务器 IP 或域名格式错误，请勿填写协议或端口：" + host, host],
    ["支付渠道配置必须是有效的 JSON 数组", "JSON"],
    [chain + "还没有配置任何一跳", name],
    [chain + "最多支持 5 跳", name, "5"],
    [hop + "的设备组不存在", name, "2"],
    ...["不是出口设备组", "没有绑定设备", "的设备没有连接地址"]
      .map(reason => [hop + "「" + group + "」" + reason, name, "2", group]),
  ];
  const en = await import("../src/i18n/index.ts?named-en");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?named-tw");
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?named-cn");
  for (const [source, ...values] of cases) {
    assert.equal(cn.tr(source), source);
    for (const { tr } of [tw, en]) {
      const result = tr(source);
      assert.notEqual(result, source);
      for (const value of values) assert.ok(result.includes(value), result);
    }
  }
  assert.equal(tw.tr("{0}天后重置", 3), "3天後重置");
  assert.equal(tw.tr("周付"), "週付");
  assert.equal(tw.tr("周"), "週");
  assert.equal(tw.tr("{0} 周", 2), "2 週");
});

test("node commands and proxy settings preserve names and external details", {
  skip: !existsSync(reporter) && "Node sources unavailable in frontend-only checkout",
}, async t => {
  mockBrowser(t, { languages: ["en"] });
  const source = readFileSync(reporter, "utf8");
  const commands = source.slice(source.indexOf('Message: "节点正在处理其他诊断'), source.indexOf("// handleCall"));
  const files = ["../internal/util/panelproxy/panelproxy.go", "service.go"];
  const go = [commands, ...files.map(file => readFileSync(join(reporter, "..", file), "utf8"))].join("\n");
  const detail = "dial [2001:db8::1]:443 $& {0}";
  const messages = new Set(["节点未确认恢复设置", "无响应消息", "节点未返回设置同步结果", "发送消息失败: " + detail]);
  for (const [, template] of go.matchAll(/(?:fmt\.Errorf\(|Message: )"([^"\n]*\p{Script=Han}[^"\n]*)"/gu)) {
    messages.add(template.replace("%s", "http").replace(/%[wv]/g, () => detail));
  }
  assert.ok(messages.size >= 38);
  for (const language of ["en", "zh-TW"]) {
    const { tr, changeLanguage } = await import(`../src/i18n/index.ts?node-command=${language}`);
    for (const message of messages) {
      const result = tr(message);
      assert.notEqual(result, message, message);
      if (message.includes(detail)) assert.ok(result.includes(detail), result);
      if (message.includes("http")) assert.ok(result.includes("http"), result);
    }
    changeLanguage("zh-TW");
  }
});

test("both Chinese locales translate FluxNode service, chain and limiter errors", async t => {
  mockBrowser(t, { languages: ["zh-CN"] });
  const name = "東京 $& {0}";
  const reason = "listen tcp [::]:8080: address already in use";
  const templates = Object.keys(simplified).filter(key => /\b(?:services?|chain|climiter|limiter)\b/.test(key));
  assert.equal(templates.length, 34);
  for (const language of ["zh-CN", "zh-TW"]) {
    const { tr, changeLanguage } = await import(`../src/i18n/index.ts?node-service=${language}`);
    const catalog = language === "zh-CN" ? simplified : traditional;
    for (const template of templates) {
      const fill = text => text.replaceAll("{0}", () => name).replaceAll("{1}", () => reason);
      assert.equal(tr(fill(template)), fill(catalog[template]), template);
    }
    const failures = ["save services failed: " + reason, "restore service " + name + " failed: " + reason];
    assert.equal(tr(failures.join("\n")), failures.map(line => tr(line)).join("\n"));
    assert.equal(tr("service status unavailable"), "service status unavailable");
    changeLanguage("zh-TW");
  }
});

test("nested system errors translate without interpreting provider text or user names", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?wrapped-en");
  assert.equal(en.tr("更新限速器失败：节点不在线"), "Failed to update rate limiter: Node offline");
  assert.equal(en.tr("节点连接已断开，已排入旧路径恢复任务"), "Node disconnected. Recovery of the previous path has been queued.");
  assert.equal(en.tr("处理异常: 余额更新失败"), "Processing error: Failed to update balance");
  assert.equal(en.tr("补记失败: 用户流量统计写入失败"), "Backfill failed: Failed to save user traffic statistics");
  assert.equal(en.tr("支付网关下单失败：节点不在线"), "Could not create the order at the payment gateway: 节点不在线");
  assert.equal(en.tr("已购买「{0}」。", "节点不在线"), "Purchased “节点不在线”.");
  assert.equal(en.tr("的状态改为「{0}」？", "Paid"), "to “Paid”?");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?wrapped-tw");
  assert.equal(tw.tr("处理异常: 更新限速器失败：limiter 香港 already exists"), "處理異常: 更新限速器失敗：限流器 香港 已存在");
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?wrapped-cn");
  assert.equal(cn.tr("链式出口第 1 跳：chain 上海 not found"), "链式出口第 1 跳：找不到转发链 上海");
});

test("TAC instructions and results update on refresh and stop on dismissal", async t => {
  mockBrowser(t, { languages: ["en"] });
  const { localizeCaptcha } = await import("../src/utils/localize-captcha.ts");
  const en = await import("../src/i18n/index.ts?captcha-en");
  let refresh;
  const previous = globalThis.MutationObserver;
  globalThis.MutationObserver = class {
    constructor(update) { refresh = update; }
    observe() {}
    disconnect() { refresh = null; }
  };
  t.after(() => {
    if (previous) globalThis.MutationObserver = previous;
    else delete globalThis.MutationObserver;
  });
  const tips = { textContent: "" };
  const slider = { textContent: "拖动滑块完成拼图", closest: () => null };
  const elements = { "#tianai-captcha-slider-move-track-font": slider, "#tianai-captcha-tips": tips };
  const container = { querySelector: id => elements[id] };
  const stop = localizeCaptcha(container, en.tr);
  assert.equal(slider.textContent, "Slide to solve the puzzle");
  slider.closest = selector => selector === ".tianai-captcha-rotate";
  tips.textContent = "验证成功,耗时0.52秒";
  refresh();
  assert.equal(slider.textContent, "Slide to rotate the image");
  assert.equal(tips.textContent, "Verified in 0.52 s");
  stop();
  assert.equal(refresh, null);
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?captcha-tw");
  const click = { textContent: "请依次点击:" };
  elements["#tianai-captcha-click-track-font"] = click;
  tips.textContent = "验证失败，请重新尝试!";
  const close = localizeCaptcha(container, tw.tr);
  assert.equal(click.textContent, "請依序點擊：");
  assert.equal(tips.textContent, "驗證失敗，請再試一次！");
  tips.textContent = "provider detail";
  refresh();
  assert.equal(tips.textContent, "provider detail");
  close();
});

test("forwarding errors preserve target addresses and translate nested path mismatches", async t => {
  mockBrowser(t, { languages: ["en"] });
  const address = "[2001:db8::1]:bad";
  const diagnostic = "无法解析目标地址: " + address;
  const mismatch = "链式出口的路径与已部署的不一致，请重新保存";
  const en = await import("../src/i18n/index.ts?forward-path-en");
  assert.equal(en.tr(diagnostic), "Cannot parse the target address: " + address);
  assert.equal(en.tr("处理异常: " + mismatch), "Processing error: The chained exit path differs from the deployed path. Save the rule again.");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?forward-path-tw");
  assert.equal(tw.tr(diagnostic), "無法解析目標位址：" + address);
  assert.equal(tw.tr("处理异常: " + mismatch), "處理異常: 鏈式出口路徑與已部署的路徑不一致，請重新儲存規則。");
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?forward-path-cn");
  assert.equal(cn.tr(diagnostic), diagnostic);
  assert.equal(cn.tr(mismatch), mismatch);
});

test("forwarding transaction errors and tunnel validation follow the backend wording", {
  skip: !existsSync(javaRoot) && "Backend sources unavailable in frontend-only checkout",
}, async t => {
  const read = file => readFileSync(join(javaRoot, "com/admin", file), "utf8");
  const service = read("service/impl/ForwardServiceImpl.java");
  const messages = new Set(Array.from(service.matchAll(/writeForwardTransaction\(\w+, "([^"]+)"/g), m => m[1]));
  assert.ok(messages.size >= 10);
  messages.add("应用入口策略失败");
  const validation = read("common/utils/FluxNodeUtil.java").match(/throw new IllegalArgumentException\("(监听地址[^"]+)"\)/);
  assert.ok(validation);
  messages.add(validation[1]);
  await checkServerMessages(t, messages);
});

test("user and grant failures translate the nested forwarding reason in both locales", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?grant-en");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?grant-tw");
  for (const { tr } of [en, tw]) {
    for (const [prefix, detail] of [
      ["权限已禁用，仍有转发未能删除：", "隧道不存在"],
      ["权限已禁用，部分转发暂停失败：", "保存状态同步任务失败"],
      ["账号已停用，仍有转发未能删除：", "转发记录删除失败"],
      ["用户信息已保存，部分转发暂停失败：", "更新状态失败"],
    ]) {
      assert.equal(tr(prefix + detail), tr(prefix + "{0}", tr(detail)));
    }
  }
  const multi = "转发 12：节点 42 暂停失败：节点不在线，节点 43 暂停失败：节点连接已断开";
  assert.equal(en.tr(multi), "Forwarding rule 12: Failed to pause on node 42: Node offline, Failed to pause on node 43: Node disconnected");
  assert.equal(tw.tr(multi), "轉發規則 12：節點 42 暫停失敗：節點離線，節點 43 暫停失敗：節點連接已斷開");
  assert.equal(en.tr("节点 42 暂停失败：external，$& {0}"), "Failed to pause on node 42: external，$& {0}");
  assert.equal(tw.tr("配置更新失败: 无法保存配置项 app_name"), "設定更新失敗: 無法儲存設定項目 app_name");
  assert.equal(en.tr("配置更新失败: 无法保存配置项 app_name"), "Failed to update settings: Could not save setting app_name");
});

test("partial device deletion reports counts and the last reason without a success-only notice", async t => {
  mockBrowser(t, { languages: ["en"] });
  const { deviceDeletionWarning } = await import("../src/utils/cleanup.ts");
  const en = await import("../src/i18n/index.ts?device-delete-en");
  const partial = "成功删除 2 / 3 个设备，其余未能删除：设备组删除失败";
  assert.equal(deviceDeletionWarning("设备组删除成功", en.tr), null);
  assert.equal(deviceDeletionWarning(null, en.tr), null);
  assert.deepEqual(deviceDeletionWarning(partial, en.tr), {
    title: "Devices deleted: 2 of 3",
    message: "The remaining devices could not be deleted. Last error: Failed to delete device group",
  });
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?device-delete-tw");
  assert.deepEqual(deviceDeletionWarning(partial, tw.tr), {
    title: "已刪除 2 / 3 個設備",
    message: "其餘設備刪除失敗，最後一筆錯誤：設備組刪除失敗",
  });
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?device-delete-cn");
  assert.equal(deviceDeletionWarning(partial, cn.tr).message, "其余设备删除失败，最后一条错误：设备组删除失败");
});

test("network and sign-in messages retain timeout and status details in both Chinese locales", async t => {
  mockBrowser(t, { languages: ["zh-CN"] });
  const cn = await import("../src/i18n/index.ts?network-cn");
  cn.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?network-tw");
  tw.changeLanguage("en");
  const en = await import("../src/i18n/index.ts?network-en");
  for (const [source, simplifiedText, traditionalText] of [
    ["timeout of 30000ms exceeded", "请求超时（30000 毫秒）", "請求逾時（30000 毫秒）"],
    ["timeout exceeded", "请求超时", "請求逾時"],
    ["Request failed with status code 502", "请求失败（HTTP 502）", "請求失敗（HTTP 502）"],
    ["Request aborted", "请求已中止", "請求已中止"],
    ["Not logged in", "未登录", "未登入"],
  ]) {
    assert.equal(cn.tr(source), simplifiedText);
    assert.equal(tw.tr(source), traditionalText);
    assert.equal(en.tr(source), source);
  }
  assert.equal(tw.tr("timeout of 850ms exceeded"), "請求逾時（850 毫秒）");
  assert.equal(tw.tr("Request failed with status code 503: upstream"), "Request failed with status code 503: upstream");
  assert.equal(tw.tr("{0}天后过期", 2), "2天後過期");
  assert.equal(cn.tr("{0}天后过期", 2), "2天后过期");
});

test("English counts use singular only for one, including captured server counts", async t => {
  mockBrowser(t, { languages: ["en"] });
  const { tr } = await import("../src/i18n/index.ts?english-counts");
  for (const [source, one] of Object.entries(singular)) {
    assert.ok(Object.hasOwn(english, source), source);
    for (const count of [0, 1, "1", 2, "12"]) {
      const template = String(count) === "1" ? one : english[source];
      const expected = template.replaceAll("{0}", String(count)).replaceAll("{1}", "detail").replaceAll("{2}", "10");
      assert.equal(tr(source, count, "detail", 10), expected, source);
    }
  }
  assert.equal(tr("已复制 {0} 条规则", 1), "Copied 1 rule");
  assert.equal(tr("已清理 {0} 项，{1} 项失败", 2, 1), "Removed 2 items, 1 failed");
  assert.equal(tr("已推送给 {0} 个用户", 0), "Applied to 0 users");
  assert.equal(tr("该节点还有 1 个隧道作为入口节点在使用，请先删除相关隧道"), "Delete the 1 tunnel using this entry node first");
  assert.equal(tr("该隧道还有 2 个转发在使用，请先删除相关转发"), "Delete the 2 forwarding rules using this tunnel first");
  assert.equal(tr("条", 1), "item");
  assert.equal(tr("个设备吗？", 1), "device?");
  assert.equal(tr("跳链路", 2), "hops");
});

test("confirmation questions attach punctuation without changing names", async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?confirmation-en");
  const name = "Tokyo $& {0}";
  assert.equal(en.tr("你确定要删除 {0} 吗？", name), "Delete Tokyo $& {0}?");
  assert.equal(en.tr("你确定要删除{0} {1}吗？", "group", name), "Delete group Tokyo $& {0}?");
  assert.equal(en.tr("你确定要重置用户") + " " + name + en.tr("的账号已用流量吗？"), "Reset usage for user Tokyo $& {0}?");
  assert.equal(en.tr("你确定要重置选中的") + " 1 " + en.tr("条规则", 1) + en.tr("的已用流量吗？"), "Reset usage for the selected 1 rule?");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?confirmation-tw");
  assert.equal(tw.tr("你确定要删除 {0} 吗？", name), "你確定要刪除 Tokyo $& {0} 嗎？");
});

test("menu and demo permission labels from the backend are localized", {
  skip: !existsSync(javaRoot) && "Backend sources unavailable in frontend-only checkout",
}, async t => {
  mockBrowser(t, { languages: ["en"] });
  const en = await import("../src/i18n/index.ts?permissions-en");
  en.changeLanguage("zh-TW");
  const tw = await import("../src/i18n/index.ts?permissions-tw");
  tw.changeLanguage("zh-CN");
  const cn = await import("../src/i18n/index.ts?permissions-cn");
  const unchanged = new Set(["商城", "推送通知", "隧道管理", "套餐管理", "隧道", "套餐排序"]);
  for (const file of ["MenuPermission.java", "DemoArea.java"]) {
    const source = readFileSync(join(javaRoot, "com/admin/common/utils", file), "utf8");
    const options = [...source.matchAll(/^\s*[A-Z_][A-Z_0-9]*\(\s*"[^"]+",\s*"([^"]+)"/gm)];
    assert.ok(options.length > 0, file);
    for (const [, label] of options) {
      assert.equal(cn.tr(label), label);
      assert.doesNotMatch(en.tr(label), /\p{Script=Han}/u, label);
      if (!unchanged.has(label)) assert.notEqual(tw.tr(label), label, label);
    }
  }
});
