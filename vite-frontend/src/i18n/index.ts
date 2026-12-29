import singular from "./en-singular.json" with { type: "json" };
import english from "./en.json" with { type: "json" };
import simplified from "./zh-CN.json" with { type: "json" };
import traditional from "./zh-TW.json" with { type: "json" };

export const languages = {
  "zh-CN": "简体中文",
  "zh-TW": "繁體中文",
  "en": "English",
} as const;
export type Language = keyof typeof languages;
export const LANGUAGE_KEY = "flux-language";

export function isLanguage(value: unknown): value is Language {
  return typeof value === "string" && Object.prototype.hasOwnProperty.call(languages, value);
}

function readLanguage(): Language {
  try {
    const value = localStorage.getItem(LANGUAGE_KEY);
    if (isLanguage(value)) return value;
  } catch {
    // Browser storage may be unavailable.
  }
  const browser = typeof window !== "undefined" ? window.navigator : undefined;
  const preferences = browser?.languages?.length ? browser.languages : [browser?.language];
  for (const tag of preferences) {
    if (!tag) continue;
    try {
      const language = new Intl.Locale(tag);
      if (language.language === "en") return "en";
      if (language.language === "zh") {
        // Explicit scripts take precedence over regional defaults (e.g. zh-Hans-HK).
        return language.maximize().script === "Hant" ? "zh-TW" : "zh-CN";
      }
    } catch {
      // Skip invalid tags and try the next browser preference.
    }
  }
  return "zh-CN";
}

export const locale = readLanguage();
if (typeof document !== "undefined") document.documentElement.lang = locale;

export function changeLanguage(value: string) {
  if (!isLanguage(value)) return;
  localStorage.setItem(LANGUAGE_KEY, value);
  if (value === locale) return;
  // Page modules build navigation, filters and column definitions at import time.
  window.location.reload();
}

const catalogs: Record<Language, Record<string, string>> = { en: english, "zh-CN": simplified, "zh-TW": traditional };

export function translateIn(language: Language, source: string): string {
  const catalog = catalogs[language];
  return Object.prototype.hasOwnProperty.call(catalog, source) ? catalog[source] : source;
}

// Only the prefix is panel text. Addresses and external error details may contain arbitrary punctuation.
const serverPrefixes = [
  "无法解析目标地址: ",
  "无法保存配置项 ",
  "未知命令类型: ",
  "无法保存节点配置: ",
  "序列化数据失败: ",
  "预处理duration字段失败: ",
  "解析服务配置失败: ",
  "解析删除请求失败: ",
  "解析暂停请求失败: ",
  "解析恢复请求失败: ",
  "解析链配置失败: ",
  "解析链删除请求失败: ",
  "解析限流器配置失败: ",
  "解析连接限制器配置失败: ",
  "解析连接限制器删除请求失败: ",
  "解析限流器删除请求失败: ",
  "解析节点设置失败: ",
  "解析节点设置版本失败: ",
  "解析现有代理设置失败: ",
  "写入config.json失败: ",
  "代理地址格式错误: ",
  "创建 SOCKS5 拨号器失败: ",
  "连接 SSH 代理失败: ",
  "通过 SSH 代理连接失败: ",
  "保存服务删除失败: ",
  "发送消息失败: ",
  "服务器 IP 或域名格式错误，请勿填写协议或端口：",
  "支付网关下单失败：",
  "支付宝下单失败：",
  "微信支付下单失败：",
  "诊断命令执行失败：",
  "DNS解析失败: ",
  "序列化TCP ping数据失败: ",
  "解析TCP ping请求失败: ",
  "序列化诊断请求数据失败: ",
  "解析诊断请求失败: ",
  "不能转发到回环或本机地址：",
  "不能转发到内网地址：",
  "不能转发到节点自身地址：",
  "不能诊断回环或本机地址：",
  "不能诊断内网地址：",
  "不能诊断节点自身地址：",
  "目标地址格式不支持：",
];

// Axios and FluxNode send these errors in English, including on Chinese panels.
// Match the more specific "configuration not found" before the generic "not found".
const englishErrorFormats: [RegExp, string][] = [
  [/^timeout of (\d+)ms exceeded$/, "timeout of {0}ms exceeded"],
  [/^Request failed with status code (\d{3})$/, "Request failed with status code {0}"],
  [/^save services failed: (.+)$/, "save services failed: {0}"],
  [/^invalid service update: service (.+) appears more than once$/, "invalid service update: service {0} appears more than once"],
  [/^running service (.+) has no configuration to restore$/, "running service {0} has no configuration to restore"],
  [/^restore paused service (.+?) failed: (.*)$/, "restore paused service {0} failed: {1}"],
  [/^restore service (.+?) failed: (.*)$/, "restore service {0} failed: {1}"],
  [/^close service (.+?) failed: (.*)$/, "close service {0} failed: {1}"],
  [/^create service (.+?) failed: (.*)$/, "create service {0} failed: {1}"],
  [/^register service (.+?) failed: (.*)$/, "register service {0} failed: {1}"],
  [/^stop service (.+?): (.*)$/, "stop service {0}: {1}"],
  [/^service (.+) configuration not found$/, "service {0} configuration not found"],
  [/^service (.+?) is paused, but its last traffic checkpoint failed: (.*)$/, "service {0} is paused, but its last traffic checkpoint failed: {1}"],
  [/^prepare pause for service (.+?) failed: (.*)$/, "prepare pause for service {0} failed: {1}"],
  [/^pause service (.+?) failed: (.*)$/, "pause service {0} failed: {1}"],
  [/^save paused services failed: (.+)$/, "save paused services failed: {0}"],
  [/^service (.+?) is paused, but finalization failed: (.*)$/, "service {0} is paused, but finalization failed: {1}"],
  [/^save paused service (.+?) traffic before resuming: (.*)$/, "save paused service {0} traffic before resuming: {1}"],
  [/^resume service (.+?) failed: (.*)$/, "resume service {0} failed: {1}"],
  [/^Failed to update config, rolling back resumed services: (.+)$/, "Failed to update config, rolling back resumed services: {0}"],
  [/^create chain (.+?) failed: (.*)$/, "create chain {0} failed: {1}"],
  [/^service (.+) already exists$/, "service {0} already exists"],
  [/^service (.+) not found$/, "service {0} not found"],
  [/^chain (.+) already exists$/, "chain {0} already exists"],
  [/^chain (.+) not found$/, "chain {0} not found"],
  [/^limiter (.+) already exists$/, "limiter {0} already exists"],
  [/^limiter (.+) not found$/, "limiter {0} not found"],
  [/^climiter (.+) already exists$/, "climiter {0} already exists"],
  [/^climiter (.+) not found$/, "climiter {0} not found"],
];

// Match only known server formats, preserving names and numbers verbatim.
// The optional index identifies a nested system error, never a name or external detail.
const serverFormats: [RegExp, string, number?][] = [
  [/^转发 (\d+)：(.+)$/s, "转发 {0}：{1}", 1],
  [/^节点 (\d+) 暂停失败：(.+)$/s, "节点 {0} 暂停失败：{1}", 1],
  [/^链式出口第 (\d+) 跳：(.+)$/s, "链式出口第 {0} 跳：{1}", 1],
  [/^使用新设置连接面板失败: (.+)$/s, "使用新设置连接面板失败: {0}", 0],
  [/^(http|tls|socks|ss) 取值必须为0或1$/, "{0} 取值必须为0或1"],
  [/^解析 (http|tls|socks|ss) 设置失败: (.+)$/s, "解析 {0} 设置失败: {1}"],
  [/^不支持的代理协议: (.*)（仅支持 socks5、ssh）$/, "不支持的代理协议: {0}（仅支持 socks5、ssh）"],
  [/^停止服务 (.+?) 失败: (.+)$/s, "停止服务 {0} 失败: {1}"],
  [/^隧道已保存，(\d+) 条转发已加入同步队列$/, "隧道已保存，{0} 条转发已加入同步队列"],
  [/^设备组「(.+)」不能作为入口使用$/, "设备组「{0}」不能作为入口使用"],
  [/^设备组「(.+)」不能作为出口使用$/, "设备组「{0}」不能作为出口使用"],
  [/^入口设备组「(.+)」不允许直接转发，请选择出口设备组$/, "入口设备组「{0}」不允许直接转发，请选择出口设备组"],
  [/^入口设备组「(.+)」只能直接转发，不能选择出口设备组$/, "入口设备组「{0}」只能直接转发，不能选择出口设备组"],
  [/^入口设备组「(.+)」不允许使用出口设备组「(.+)」$/, "入口设备组「{0}」不允许使用出口设备组「{1}」"],
  [/^出口设备组「(.+)」不允许使用入口设备组「(.+)」$/, "出口设备组「{0}」不允许使用入口设备组「{1}」"],
  [/^链式出口第 (\d+) 跳的端口已满，无法分配新端口$/, "链式出口第 {0} 跳的端口已满，无法分配新端口"],
  [/^指定的入口端口 (\d+) 已被占用或不在允许范围内$/, "指定的入口端口 {0} 已被占用或不在允许范围内"],
  [/^转发 (\d+) 的配置同步失败$/, "转发 {0} 的配置同步失败"],
  [/^转发 (\d+) 的入口策略同步失败$/, "转发 {0} 的入口策略同步失败"],
  [/^等待节点 (\d+) 上线清理旧出口$/, "等待节点 {0} 上线清理旧出口"],
  [/^第 (\d+) 行的代码超过 100 个字符$/, "第 {0} 行的代码超过 100 个字符"],
  [/^(?:用户)?用户总转发数量已达上限，当前限制：(\d+)个$/, "用户总转发数量已达上限，当前限制：{0}个"],
  [/^无权限使用设备组：(.+)$/, "无权限使用设备组：{0}"],
  [/^转发「(.+)」的入口端口已被占用或不在允许范围内$/, "转发「{0}」的入口端口已被占用或不在允许范围内"],
  [/^转发「(.+)」的出口没有可用端口$/, "转发「{0}」的出口没有可用端口"],
  [/^该节点还有 (\d+) 个隧道作为入口节点在使用，请先删除相关隧道$/, "该节点还有 {0} 个隧道作为入口节点在使用，请先删除相关隧道"],
  [/^该节点还有 (\d+) 个隧道作为出口节点在使用，请先删除相关隧道$/, "该节点还有 {0} 个隧道作为出口节点在使用，请先删除相关隧道"],
  [/^该隧道还有 (\d+) 个用户权限关联，请先取消用户权限分配$/, "该隧道还有 {0} 个用户权限关联，请先取消用户权限分配"],
  [/^该隧道还有 (\d+) 个转发在使用，请先删除相关转发$/, "该隧道还有 {0} 个转发在使用，请先删除相关转发"],
  [/^未知的任务类型: (.+)$/, "未知的任务类型: {0}"],
  [/^处理异常: (.+)$/s, "处理异常: {0}", 0],
  [/^配置更新失败: (.+)$/s, "配置更新失败: {0}", 0],
  [/^支付渠道「(.+)」仍有待付款订单。可以先停用该渠道，待订单处理完毕后再删除或修改验证资料。$/, "支付渠道「{0}」仍有待付款订单。可以先停用该渠道，待订单处理完毕后再删除或修改验证资料。"],
  [/^请完善支付渠道「(.+)」的配置后再启用$/, "请完善支付渠道「{0}」的配置后再启用"],
  [/^权限已禁用，仍有转发未能删除：(.+)$/s, "权限已禁用，仍有转发未能删除：{0}", 0],
  [/^权限已禁用，部分转发暂停失败：(.+)$/s, "权限已禁用，部分转发暂停失败：{0}", 0],
  [/^所选套餐仍有 (\d+) 个可用兑换码，请先处理兑换码或隐藏套餐$/, "所选套餐仍有 {0} 个可用兑换码，请先处理兑换码或隐藏套餐"],
  [/^链式出口「(.+)」还没有配置任何一跳$/, "链式出口「{0}」还没有配置任何一跳"],
  [/^链式出口「(.+)」最多支持 (\d+) 跳$/, "链式出口「{0}」最多支持 {1} 跳"],
  [/^链式出口「(.+)」第 (\d+) 跳的设备组不存在$/, "链式出口「{0}」第 {1} 跳的设备组不存在"],
  [/^链式出口「(.+)」第 (\d+) 跳「(.+)」不是出口设备组$/, "链式出口「{0}」第 {1} 跳「{2}」不是出口设备组"],
  [/^链式出口「(.+)」第 (\d+) 跳「(.+)」没有绑定设备$/, "链式出口「{0}」第 {1} 跳「{2}」没有绑定设备"],
  [/^链式出口「(.+)」第 (\d+) 跳「(.+)」的设备没有连接地址$/, "链式出口「{0}」第 {1} 跳「{2}」的设备没有连接地址"],
  [/^链式出口最多支持 (\d+) 跳$/, "链式出口最多支持 {0} 跳"],
  [/^第 (\d+) 跳未选择出口设备组$/, "第 {0} 跳未选择出口设备组"],
  [/^第 (\d+) 跳不能选择自身$/, "第 {0} 跳不能选择自身"],
  [/^第 (\d+) 跳选择的设备组不存在$/, "第 {0} 跳选择的设备组不存在"],
  [/^第 (\d+) 跳「(.+)」不是出口设备组，链式出口的每一跳都必须是出口设备组$/, "第 {0} 跳「{1}」不是出口设备组，链式出口的每一跳都必须是出口设备组"],
  [/^已重置 (\d+) 台设备，(\d+) 台设备重置失败$/, "已重置 {0} 台设备，{1} 台设备重置失败"],
  [/^故障转移组「(.+)」不是出口设备组$/, "故障转移组「{0}」不是出口设备组"],
  [/^用户信息已保存，部分转发暂停失败：(.+)$/s, "用户信息已保存，部分转发暂停失败：{0}", 0],
  [/^账号已停用，仍有转发未能删除：(.+)$/s, "账号已停用，仍有转发未能删除：{0}", 0],
  [/^删除用户时发生错误：(.+)$/s, "删除用户时发生错误：{0}", 0],
  [/^重置密码时发生错误：(.+)$/s, "重置密码时发生错误：{0}", 0],
  [/^付款方式值不能超过 (\d+) 个字符$/, "付款方式值不能超过 {0} 个字符"],
  [/^下发转发配置失败：(.+)$/s, "下发转发配置失败：{0}", 0],
  [/^链式出口第 (\d+) 跳的节点不存在$/, "链式出口第 {0} 跳的节点不存在"],
  [/^节点 (\d+) 不在线，请等相关节点上线后再切换转发路径$/, "节点 {0} 不在线，请等相关节点上线后再切换转发路径"],
  [/^(.+)，已排入旧路径恢复任务$/s, "{0}，已排入旧路径恢复任务", 0],
  [/^更新限速器失败：(.+)$/s, "更新限速器失败：{0}", 0],
  [/^节点 (\d+) 不在线，等待同步设备组配置$/, "节点 {0} 不在线，等待同步设备组配置"],
  [/^补记失败: (.+)$/s, "补记失败: {0}", 0],
  [/^诊断执行异常: (.+)$/s, "诊断执行异常: {0}", 0],
  [/^充值金额不能低于最小充值金额 (\d+(?:\.\d+)?) 元$/, "充值金额不能低于最小充值金额 {0} 元"],
  [/^TokenPay 币种不能超过 (\d+) 个字符$/, "TokenPay 币种不能超过 {0} 个字符"],
];

// Only translate UI strings. Interpolated names and user content stay untouched.
export function tr(source: string, ...values: unknown[]): string {
  if (!values.length) return translateServerMessage(source);
  // Counts from server message captures are strings, while UI counts are numbers.
  const isOne = values[0] === 1 || values[0] === "1";
  const message = locale === "en" && isOne && Object.prototype.hasOwnProperty.call(singular, source)
    ? singular[source as keyof typeof singular]
    : translateIn(locale, source);
  return message.replace(/\{(\d+)\}/g, (token, index) =>
    Number(index) < values.length ? String(values[Number(index)]) : token
  );
}

function translateServerMessage(source: string, depth = 0): string {
  const catalog = catalogs[locale];
  if (Object.prototype.hasOwnProperty.call(catalog, source)) return catalog[source];
  if (depth >= 5 || (locale === "zh-CN" && !/[a-zA-Z]/.test(source))) return source;

  for (const prefix of serverPrefixes) {
    if (!source.startsWith(prefix)) continue;
    const detail = source.slice(prefix.length);
    const fallback = prefix.endsWith("下单失败：") && detail === "未知错误";
    return tr(prefix + "{0}", fallback ? tr("未知错误") : detail);
  }
  // Go joins rollback failures with newlines. Keep unrecognized lines verbatim.
  if (locale !== "en" && /^[A-Za-z]+ /.test(source)) {
    const localized = source.split("\n").map(line => {
      for (const [pattern, template] of englishErrorFormats) {
        const match = pattern.exec(line);
        if (match) return tr(template, ...match.slice(1));
      }
      return /^[A-Za-z]/.test(line) ? translateIn(locale, line) : line;
    }).join("\n");
    if (localized !== source) return localized;
  }

  // pauseOnNodes joins several failures. Commas within a node's own error belong to that error.
  if (/^(?:节点 \d+ 暂停失败：|[入出]口节点不存在，)/.test(source)) {
    const errors = source.split(/，(?=节点 \d+ 暂停失败：|[入出]口节点不存在(?:，|$))/);
    if (errors.length > 1) {
      return errors.map(error => translateServerMessage(error, depth + 1)).join(tr("，"));
    }
  }
  for (const [pattern, template, nested] of serverFormats) {
    const match = pattern.exec(source);
    if (!match) continue;
    if (locale === "zh-CN" && nested === undefined) return source;
    const values = match.slice(1);
    if (nested !== undefined) values[nested] = translateServerMessage(values[nested], depth + 1);
    return tr(template, ...values);
  }
  return source;
}
