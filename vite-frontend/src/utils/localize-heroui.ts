import { locale, tr } from "../i18n/index.ts";

// HeroUI writes these labels internally, even when its provider has a locale.
// Include portals and late-mounted controls, but leave custom labels alone.
export function localizeHeroUIControls() {
  if (locale === "en") return;

  const labels = new Map([
    ["Close", tr("关闭")],
    ["clear input", tr("清除输入")],
    ["clear selection", tr("清除选择")],
    ["Loading", tr("加载中…")],
  ]);
  const selector = [
    '[role="dialog"] > button[aria-label="Close"]',
    '[data-slot="clear-button"][aria-label="clear input"]',
    '[data-slot="clear-button"][aria-label="clear selection"]',
    '[data-loading="true"] > div[aria-label="Loading"]',
  ].join(",");

  function translate(element: Element) {
    const label = labels.get(element.getAttribute("aria-label") ?? "");
    if (label) element.setAttribute("aria-label", label);
  }

  const observer = new MutationObserver(records => {
    for (const record of records) {
      for (const node of record.addedNodes) {
        if (!(node instanceof Element) || !node.isConnected) continue;
        if (node.matches(selector)) translate(node);
        if (node.childElementCount) node.querySelectorAll(selector).forEach(translate);
      }
    }
  });
  observer.observe(document.body, { childList: true, subtree: true });
  document.querySelectorAll(selector).forEach(translate);
  return () => observer.disconnect();
}
