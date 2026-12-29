import type { tr } from "../i18n/index.ts";

// TAC recreates its controls when a challenge is refreshed. Only touch the
// instruction and result labels, leaving challenge images and inputs intact.
export function localizeCaptcha(container: HTMLElement, translate: typeof tr) {
  const update = () => {
    const slider = container.querySelector("#tianai-captcha-slider-move-track-font");
    if (slider) {
      const instruction = slider.closest(".tianai-captcha-rotate")
        ? translate("拖动滑块旋转图片")
        : slider.closest(".tianai-captcha-concat")
          ? translate("拖动滑块完成图片拼接")
          : translate("拖动滑块完成拼图");
      if (slider.textContent !== instruction) slider.textContent = instruction;
    }
    const click = container.querySelector("#tianai-captcha-click-track-font");
    if (click?.textContent === "请依次点击:") {
      const instruction = translate("请依次点击:");
      if (click.textContent !== instruction) click.textContent = instruction;
    }
    const tips = container.querySelector("#tianai-captcha-tips");
    if (!tips?.textContent) return;
    const text = tips.textContent;
    const elapsed = /^验证成功,耗时([\d.]+)秒$/.exec(text);
    if (elapsed) {
      const success = translate("验证成功,耗时{0}秒", elapsed[1]);
      if (success !== text) tips.textContent = success;
    } else if (text === "验证失败，请重新尝试!" || text === "验证码被黑洞吸走了！") {
      const failure = translate(text);
      if (failure !== text) tips.textContent = failure;
    }
  };
  const observer = new MutationObserver(update);
  observer.observe(container, { childList: true, subtree: true, characterData: true });
  update();
  return () => observer.disconnect();
}
