import { locale, tr } from "../i18n/index.ts";
import { sha256 } from '@noble/hashes/sha2';
import { bytesToHex } from '@noble/hashes/utils';

export interface WalletRequest {
  requestId: string;
  renewalState?: string;
  previousOrderNo?: string;
  replaceCancelledOrderNo?: string;
}

export interface WalletOrderReceipt {
  previousOrderNo: string;
  amount: number;
  paidTime: number;
}

export function formatWalletOrderReceipt(receipt: WalletOrderReceipt) {
  return tr("此项目已有订单 {0}，金额 {1} 元，完成于 {2}。", receipt.previousOrderNo, receipt.amount, new Date(receipt.paidTime).toLocaleString(locale));
}

const tabRequests = new Map<string, WalletRequest>();
let database: Promise<IDBDatabase> | undefined;

function readRequest(storage: Storage, key: string): WalletRequest | undefined {
  return parseRequest(storage.getItem(key));
}

function parseRequest(value: string | null): WalletRequest | undefined {
  if (!value) return undefined;
  // Earlier clients stored just the request ID in sessionStorage.
  if (/^[0-9a-f]{32}$/.test(value)) return { requestId: value };
  const request = JSON.parse(value) as WalletRequest | null;
  return request && /^[0-9a-f]{32}$/.test(request.requestId) ? request : undefined;
}

/** 只有带兑换码的旧键含有凭证；其它订单保留原有的重试键。 */
export function walletStorageKey(key: string): string {
  if (!key.startsWith('wallet-order:') || !key.includes('"redeemCode":')) return key;
  return 'wallet-order:v2:' + bytesToHex(sha256(key));
}

function migrateWebStorage(storage: Storage) {
  for (const oldKey of Object.keys(storage)) {
    const key = walletStorageKey(oldKey);
    if (key === oldKey) continue;
    try {
      const value = storage.getItem(oldKey);
      if (value === null) continue;
      if (storage.getItem(key) === null) {
        try {
          storage.setItem(key, value);
        } catch {
          // 配额不足时先释放旧键的空间，再写入摘要键。
          storage.removeItem(oldKey);
          try {
            storage.setItem(key, value);
          } catch {
            const request = parseRequest(value);
            if (request) {
              tabRequests.set(key, request);
              void updateSharedRequest(key, saved => saved ?? request);
            }
          }
          continue;
        }
      }
      storage.removeItem(oldKey);
    } catch {
      // 单个损坏或不可访问的记录不影响其余记录。
    }
  }
}

export function migrateWalletStorage() {
  for (const name of ['localStorage', 'sessionStorage'] as const) {
    try { migrateWebStorage(window[name]); } catch { /* 存储不可用时仍支持内存重试。 */ }
  }
  void openDatabase().catch(() => {});
}

function openDatabase() {
  database ??= new Promise((resolve, reject) => {
    const request = window.indexedDB.open('flux-panel-wallet', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('requests');
    request.onsuccess = () => {
      const db = request.result;
      const transaction = db.transaction('requests', 'readwrite');
      const store = transaction.objectStore('requests');
      const scan = store.openCursor();
      scan.onsuccess = () => {
        const cursor = scan.result;
        if (!cursor) return;
        const key = typeof cursor.key === 'string' ? walletStorageKey(cursor.key) : cursor.key;
        if (key === cursor.key) {
          cursor.continue();
          return;
        }
        const existing = store.get(key);
        existing.onsuccess = () => {
          if (existing.result === undefined) store.put(cursor.value, key);
          cursor.delete();
          cursor.continue();
        };
      };
      transaction.oncomplete = () => resolve(db);
      transaction.onabort = () => { db.close(); reject(transaction.error); };
    };
    request.onerror = () => reject(request.error);
    request.onblocked = () => reject(new Error('Wallet request storage is blocked'));
  });
  return database;
}

function readSharedFallback(key: string) {
  try {
    return readRequest(window.localStorage, key);
  } catch {
    return undefined;
  }
}

function writeSharedFallback(key: string, before?: WalletRequest, next?: WalletRequest) {
  try {
    if (readSharedFallback(key)?.requestId !== before?.requestId) return;
    if (next) window.localStorage.setItem(key, JSON.stringify(next));
    else window.localStorage.removeItem(key);
  } catch {
    // IndexedDB and tab storage can still retain the request.
  }
}

async function updateSharedRequest(key: string, update: (saved?: WalletRequest) => WalletRequest | undefined) {
  try {
    const db = await openDatabase();
    // A read/write transaction lets two tabs opening the same order share one request ID.
    return await new Promise<WalletRequest | undefined>((resolve, reject) => {
      const transaction = db.transaction('requests', 'readwrite');
      const requests = transaction.objectStore('requests');
      const read = requests.get(key);
      let next: WalletRequest | undefined;
      let fallback: WalletRequest | undefined;
      read.onsuccess = () => {
        const saved = read.result as WalletRequest | undefined;
        fallback = readSharedFallback(key);
        next = update(saved ?? fallback);
        if (next !== saved) {
          if (next) requests.put(next, key);
          else requests.delete(key);
        }
      };
      transaction.oncomplete = () => {
        writeSharedFallback(key, fallback, next);
        resolve(next);
      };
      transaction.onabort = () => reject(transaction.error);
    });
  } catch {
    // Some browser privacy settings disable IndexedDB but still allow localStorage.
    const saved = readSharedFallback(key);
    const next = update(saved);
    writeSharedFallback(key, saved, next);
    return next;
  }
}

export async function getWalletRequest(key: string, checkout?: Omit<WalletRequest, 'requestId'>): Promise<WalletRequest> {
  let local = tabRequests.get(key);
  if (!local) {
    try {
      local = readRequest(window.sessionStorage, key);
    } catch {
      // The in-memory copy can still be reused while this tab is open.
    }
  }
  const newRequest = () => ({
    requestId: Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join(''),
    ...checkout,
  });
  const shared = await updateSharedRequest(key, saved => saved ?? local ?? newRequest());
  const request = local ?? shared ?? newRequest();
  tabRequests.set(key, request);
  try {
    window.sessionStorage.setItem(key, JSON.stringify(request));
  } catch {
    // Retain the in-memory copy if browser storage is unavailable.
  }
  return request;
}

export async function completeWalletRequest(key: string, requestId: string) {
  if (tabRequests.get(key)?.requestId === requestId) {
    tabRequests.delete(key);
    try {
      window.sessionStorage.removeItem(key);
    } catch {
      // The in-memory copy has already been cleared.
    }
  }
  await updateSharedRequest(key, saved => saved?.requestId === requestId ? undefined : saved);
}
