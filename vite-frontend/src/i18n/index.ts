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

function isLanguage(value: unknown): value is Language {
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

const messages: Record<string, string> = { en: english, "zh-CN": simplified, "zh-TW": traditional }[locale];

// Only translate UI strings. Interpolated names and user content stay untouched.
export function tr(source: string, ...values: unknown[]): string {
  const message = Object.prototype.hasOwnProperty.call(messages, source) ? messages[source] : source;
  if (!values.length) return message;
  return message.replace(/\{(\d+)\}/g, (token, index) =>
    Number(index) < values.length ? String(values[Number(index)]) : token
  );
}
