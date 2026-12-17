import type { transactionRows } from "./nwc";

type Reads = { balance: number; history: ReturnType<typeof transactionRows> };
type Kind = keyof Reads;
export type Snapshot<K extends Kind> = { at: number; value: Reads[K] };
const slot = (owner: string, kind: Kind) => `canopy.wallet.v1.${owner}.${kind}`;
const encoder = new TextEncoder();

// Separate from synced settings. Bind each encrypted display snapshot to the
// signed-in account, read type and exact high-entropy NWC connection.
async function cacheKey(owner: string, uri: string, kind: Kind) {
  const material = await crypto.subtle.importKey("raw", encoder.encode(uri), "HKDF", false, ["deriveKey"]);
  return crypto.subtle.deriveKey({
    name: "HKDF", hash: "SHA-256", salt: encoder.encode(owner), info: encoder.encode(slot(owner, kind)),
  }, material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}

export function clearWalletCache(owner: string) {
  try {
    localStorage.removeItem(slot(owner, "balance"));
    localStorage.removeItem(slot(owner, "history"));
  } catch { /* Storage can be disabled. */ }
}

export async function readSnapshot<K extends Kind>(owner: string, uri: string, kind: K): Promise<Snapshot<K> | undefined> {
  try {
    const raw = localStorage.getItem(slot(owner, kind));
    if (!raw || raw.length > 16384) return;
    const bytes = Uint8Array.from(atob(raw), c => c.charCodeAt(0));
    const data = await crypto.subtle.decrypt({ name: "AES-GCM", iv: bytes.slice(0, 12) },
      await cacheKey(owner, uri, kind), bytes.slice(12));
    const saved = JSON.parse(new TextDecoder().decode(data));
    if (Number.isSafeInteger(saved.at) && saved.at <= Date.now()) return saved;
  } catch { /* Corruption, a different connection or unavailable storage is a cache miss. */ }
}

export async function saveSnapshot<K extends Kind>(owner: string, uri: string, kind: K,
  saved: Snapshot<K>, stillCurrent: () => boolean) {
  try {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ciphertext = await crypto.subtle.encrypt({ name: "AES-GCM", iv },
      await cacheKey(owner, uri, kind), encoder.encode(JSON.stringify(saved)));
    if (stillCurrent()) localStorage.setItem(slot(owner, kind), btoa(String.fromCharCode(...iv, ...new Uint8Array(ciphertext))));
  } catch { /* A wallet read must succeed even with private storage disabled. */ }
}
