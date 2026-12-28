import { tr } from "../i18n/index.ts";
import { useSyncExternalStore } from 'react';
import { getConfigs } from '@/api';

export type SiteConfig = typeof siteConfig;

// 缓存相关常量
const CACHE_PREFIX = 'config_';
const VERSION = "1.4.3";
const APP_VERSION = "1.0.3";

// 与后端的机密配置名单一致，支付渠道还包含嵌套的商户凭证。
const isSensitiveConfig = (key: string) =>
  key === 'payment_config_json' || key === 'telegram_webhook_url' || key.includes('secret') || key.includes('token');

/** 面板版本号：构建日期（YYYYMMDD），由 vite.config.ts 在构建时写入 */
export const PANEL_VERSION = __PANEL_VERSION__;

// 缓存工具函数
export const configCache = {
  // 获取缓存的配置
  get: (key: string): string | null => {
    if (isSensitiveConfig(key)) return null;
    return localStorage.getItem(CACHE_PREFIX + key);
  },

  // 设置缓存的配置
  set: (key: string, value: string): void => {
    if (isSensitiveConfig(key)) return;
    try {
      localStorage.setItem(CACHE_PREFIX + key, value);
    } catch {
      // 缓存空间不足或被禁用时，仍使用 API 返回的配置。
    }
  },

  // 删除指定配置的缓存
  remove: (key: string): void => {
    const cacheKey = CACHE_PREFIX + key;
    try {
      localStorage.removeItem(cacheKey);
    } catch {
      // 存储不可用时仍允许当前页面应用已保存的配置。
    }
  },

  // 清空所有配置缓存
  clear: (): void => {
   // 获取所有localStorage的key
   const keys = Object.keys(localStorage);
   keys.forEach(key => {
     if (key.startsWith(CACHE_PREFIX)) {
       localStorage.removeItem(key);
     }
   });
  }
};

/** 同步读取本地配置缓存，用于页面首次渲染，避免等 API 返回后界面状态跳变。 */
export function getCachedConfigSync(key: string): string | null {
  try {
    return configCache.get(key);
  } catch {
    return null;
  }
}

export const siteConfig = {
  name: getCachedConfigSync('app_name') ?? '',
  version: VERSION,
  app_version: APP_VERSION,
};

const nameListeners = new Set<() => void>();
const subscribeName = (listener: () => void) => {
  nameListeners.add(listener);
  return () => { nameListeners.delete(listener); };
};
export const useSiteName = () => useSyncExternalStore(subscribeName, () => siteConfig.name);

let nameRevision = 0;
function applySiteName(value: string) {
  const name = value || 'flux';
  configCache.set('app_name', name);
  if (siteConfig.name === name) return;
  siteConfig.name = name;
  document.title = name;
  document.querySelectorAll<HTMLMetaElement>('meta[property="og:title"], meta[property="og:description"], meta[name="description"]')
    .forEach(meta => { meta.content = name; });
  nameListeners.forEach(notify => notify());
}

export function saveSiteName(value: string) {
  nameRevision++;
  applySiteName(value);
}

// 编辑页面须以服务器返回的配置为准，加载失败时不能把缓存当成完整配置。
export const fetchSiteConfigs = async (publicOnly = false): Promise<Record<string, string>> => {
  const revision = nameRevision;
  const response = await getConfigs(publicOnly);
  if (response.code !== 0 || !response.data
    || typeof response.data !== 'object' || Array.isArray(response.data)) {
    throw new Error(tr(response.msg || "加载配置失败"));
  }
  const configs: Record<string, string> = response.data;
  Object.entries(configs).forEach(([key, value]) => {
    if (key !== 'app_name') configCache.set(key, value);
    else if (revision === nameRevision) applySiteName(value);
  });
  return configs;
};

export const getCachedConfigs = async (publicOnly = false): Promise<Record<string, string>> => {
  try {
    return await fetchSiteConfigs(publicOnly);
  } catch {
    const appName = getCachedConfigSync('app_name');
    return appName === null ? {} : { app_name: appName };
  }
};

export const clearConfigCache = (keys?: string[]) => {
  if (keys && keys.length > 0) {
    // 删除指定的配置缓存
    keys.forEach(key => configCache.remove(key));
  } else {
    // 清空所有配置缓存
    configCache.clear();
  }
};

// 清除旧版本遗留的敏感配置缓存。
if (typeof window !== 'undefined') {
  try {
    Object.keys(localStorage).forEach(key => {
      if (key.startsWith(CACHE_PREFIX) && isSensitiveConfig(key.slice(CACHE_PREFIX.length))) {
        localStorage.removeItem(key);
      }
    });
  } catch {
    // 浏览器禁用存储时仍可从 API 读取配置。
  }
}
