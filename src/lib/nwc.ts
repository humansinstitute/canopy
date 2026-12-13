import { parseLightningAddress } from "./lightning-address";
import { changeSetting, readSetting } from "./settings-state";
import type { RelayPool } from "applesauce-relay";
import { nip04, nip44 } from "nostr-tools";
import { finalizeEvent, getPublicKey, verifyEvent, type NostrEvent } from "nostr-tools/pure";
import { hexToBytes } from "nostr-tools/utils";
import { lastValueFrom, toArray, type Subscription } from "rxjs";

export interface NwcConnection {
  walletPubkey: string;
  secret: string;
  relays: string[];
}

export interface NwcPaymentResult {
  preimage: string;
  feesPaid?: number;
  requestId: string;
}

type NwcPool = Pick<RelayPool, "publish" | "request" | "subscription">;
type Encryption = "nip44_v2" | "nip04";

const HEX_32 = /^[0-9a-f]{64}$/i;
const MAX_URI_LENGTH = 4_096;
const RESPONSE_TIMEOUT_MS = 20_000;

function normalizeRelay(raw: string): string | null {
  try {
    const url = new URL(raw);
    if (url.protocol !== "wss:" || !url.hostname || url.username || url.password || url.hash) return null;
    url.pathname = url.pathname.replace(/\/$/, "") || "/";
    return url.toString().replace(/\/$/, "");
  } catch {
    return null;
  }
}

export function parseNwcConnection(connectionUri: string): NwcConnection {
  const raw = connectionUri.trim();
  if (!raw || raw.length > MAX_URI_LENGTH) throw new Error("Paste a valid Nostr Wallet Connect URI.");
  let url: URL;
  try { url = new URL(raw); } catch { throw new Error("Paste a valid Nostr Wallet Connect URI."); }
  if (url.protocol !== "nostr+walletconnect:" || url.username || url.password || url.hash) throw new Error("The wallet connection must use a nostr+walletconnect URI.");
  const walletPubkey = (url.hostname || url.pathname.replace(/^\/+/, "")).toLowerCase();
  const secret = (url.searchParams.get("secret") || "").toLowerCase();
  if (!HEX_32.test(walletPubkey) || !HEX_32.test(secret)) throw new Error("The wallet connection has an invalid NIP-47 key.");
  const requestedRelays = url.searchParams.getAll("relay");
  const relays = [...new Set(requestedRelays.map(normalizeRelay).filter((relay): relay is string => Boolean(relay)))];
  if (!requestedRelays.length || relays.length !== requestedRelays.length || relays.length > 5) throw new Error("The wallet connection must contain one to five secure WSS relays.");
  return { walletPubkey, secret, relays };
}

export function nwcConnectionSummary(connectionUri: string): string {
  const connection = parseNwcConnection(connectionUri);
  return `${connection.walletPubkey.slice(0, 8)}…${connection.walletPubkey.slice(-6)} · ${connection.relays.length} relay${connection.relays.length === 1 ? "" : "s"}`;
}

const storageKey = (pubkey: string) => `canopy.nwc.${pubkey}`;

export function loadNwcConnection(pubkey: string): string | undefined {
  let value: string;
  try { const saved = readSetting(pubkey, "nwc"); value = (saved ? saved.value : localStorage.getItem(storageKey(pubkey))) as string || ""; } catch { return undefined; }
  if (!value) return undefined;
  try { parseNwcConnection(value); return value; } catch { localStorage.removeItem(storageKey(pubkey)); return undefined; }
}

export function saveNwcConnection(pubkey: string, connectionUri: string): string {
  parseNwcConnection(connectionUri);
  const value = connectionUri.trim();
  changeSetting(pubkey, "nwc", value);
  // Retain compatibility for existing local clients; the atomic settings record takes precedence.
  try { localStorage.setItem(storageKey(pubkey), value); } catch { /* Already persisted atomically. */ }
  return value;
}

export function clearNwcConnection(pubkey: string): void {
  changeSetting(pubkey, "nwc", null);
  localStorage.removeItem(storageKey(pubkey));
}

function encryptionFromInfo(info: NostrEvent | undefined): Encryption {
  const advertised = info?.tags.find(([name]) => name === "encryption")?.[1]?.split(/\s+/).filter(Boolean);
  if (!advertised?.length) return "nip04";
  if (advertised.includes("nip44_v2")) return "nip44_v2";
  if (advertised.includes("nip04")) return "nip04";
  throw new Error("This wallet does not advertise a supported NIP-47 encryption mode.");
}

function encryptPayload(encryption: Encryption, secretKey: Uint8Array, walletPubkey: string, payload: string): string {
  return encryption === "nip44_v2"
    ? nip44.v2.encrypt(payload, nip44.v2.utils.getConversationKey(secretKey, walletPubkey))
    : nip04.encrypt(secretKey, walletPubkey, payload);
}

function decryptPayload(encryption: Encryption, secretKey: Uint8Array, walletPubkey: string, payload: string): string {
  if (payload.length > 65_536) throw new Error("The wallet returned an oversized NIP-47 response.");
  return encryption === "nip44_v2"
    ? nip44.v2.decrypt(payload, nip44.v2.utils.getConversationKey(secretKey, walletPubkey))
    : nip04.decrypt(secretKey, walletPubkey, payload);
}

async function walletInfo(connection: NwcConnection, pool: NwcPool): Promise<NostrEvent | undefined> {
  const events = await lastValueFrom(pool.request(connection.relays, { kinds: [13_194], authors: [connection.walletPubkey], limit: 1 }, { timeout: 5_000, reconnect: 1 }).pipe(toArray()), { defaultValue: [] });
  return events.filter(event => event.pubkey === connection.walletPubkey && event.kind === 13_194 && verifyEvent(event)).sort((a, b) => b.created_at - a.created_at)[0] as NostrEvent | undefined;
}

export async function payInvoiceWithNwc(connectionUri: string, invoice: string, pool: NwcPool, timeoutMs = RESPONSE_TIMEOUT_MS): Promise<NwcPaymentResult> {
  if (!/^ln(?:bc|tb|bcrt)[0-9a-z]+$/i.test(invoice) || invoice.length > 8_000) throw new Error("Cannot send an invalid Lightning invoice to the wallet.");
  const { result, requestId } = await walletRequest(connectionUri, pool, "pay_invoice", { invoice }, timeoutMs);
  if (typeof result.preimage !== "string") throw new Error("Invalid payment response.");
  return { preimage: result.preimage, feesPaid: typeof result.fees_paid === "number" ? result.fees_paid : undefined, requestId };
}

export class WalletDeclined extends Error {}

export async function makeInvoiceWithNwc(connectionUri: string, sats: number, pool: NwcPool, note = "") {
  if (!Number.isSafeInteger(sats) || sats <= 0 || !Number.isSafeInteger(sats * 1000)) throw new Error("Enter a positive whole number of sats.");
  const { result } = await walletRequest(connectionUri, pool, "make_invoice", { amount: sats * 1000, description: note.trim().slice(0, 140) || "Canopy" });
  if (typeof result.invoice !== "string") throw new Error("Missing invoice.");
  return result.invoice;
}

export async function balanceWithNwc(connectionUri: string, pool: NwcPool) {
  const { result } = await walletRequest(connectionUri, pool, "get_balance", {});
  if (typeof result.balance !== "number" || !Number.isSafeInteger(result.balance) || result.balance < 0) throw new Error("Invalid balance.");
  return result.balance / 1000;
}

export async function addressWithNwc(connectionUri: string, pool: NwcPool) {
  const { result } = await walletRequest(connectionUri, pool, "get_info", {});
  if (result.lud16 == null || result.lud16 === "") return;
  if (typeof result.lud16 !== "string" || result.lud16.includes(":")) throw new Error("Invalid address.");
  parseLightningAddress(result.lud16);
  return result.lud16.trim();
}

function whole(value: unknown) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) throw new Error("Invalid transaction.");
  return value;
}

// Keep only fields shown on screen. Wallet responses can also contain invoices and preimages.
export function transactionRows(raw: unknown) {
  if (!Array.isArray(raw)) throw new Error("Invalid history.");
  return raw.slice(0, 20).map(row => {
    const created = whole(row.created_at);
    if (created > 253402300799 || !["incoming", "outgoing"].includes(row.type)) throw new Error("Invalid transaction.");
    const status = !row.state || row.state === "pending"
      ? row.settled_at > 0 ? "settled" : row.expires_at > 0 && row.expires_at * 1000 <= Date.now() ? "expired" : "pending"
      : ["settled", "failed", "expired", "accepted"].includes(row.state) ? String(row.state) : "unknown";
    return { incoming: row.type === "incoming", sats: whole(row.amount) / 1000, created, status,
      fee: row.fees_paid == null ? undefined : whole(row.fees_paid) / 1000 };
  }).sort((a, b) => b.created - a.created);
}

export async function historyWithNwc(connectionUri: string, pool: NwcPool) {
  const { result } = await walletRequest(connectionUri, pool, "list_transactions", { limit: 20, unpaid: true });
  return transactionRows(result.transactions);
}

async function walletRequest(connectionUri: string, pool: NwcPool, method: "pay_invoice" | "make_invoice" | "get_balance" | "get_info" | "list_transactions", params: Record<string, unknown>, timeoutMs = RESPONSE_TIMEOUT_MS) {
  const connection = parseNwcConnection(connectionUri);
  const secretKey = hexToBytes(connection.secret);
  const clientPubkey = getPublicKey(secretKey);
  let info: NostrEvent | undefined;
  try { info = await walletInfo(connection, pool); }
  catch { throw new WalletDeclined("Could not read wallet permissions. Check the wallet and its relays."); }
  if (!info) throw new WalletDeclined("This wallet has not published its required NIP-47 info event.");
  if (!info.content.split(/\s+/).includes(method)) throw new WalletDeclined(`This connection is not allowed to use ${method}. Check its permissions in your wallet.`);
  const encryption = encryptionFromInfo(info);
  const request = finalizeEvent({
    kind: 23_194,
    created_at: Math.floor(Date.now() / 1_000),
    tags: [
      ["p", connection.walletPubkey],
      ["expiration", String(Math.floor(Date.now() / 1_000) + Math.ceil(timeoutMs / 1_000) + 15)],
      ...(encryption === "nip44_v2" ? [["encryption", "nip44_v2"]] : []),
    ],
    content: encryptPayload(encryption, secretKey, connection.walletPubkey, JSON.stringify({ method, params })),
  }, secretKey);

  let cancelResponse = () => undefined;
  const responsePromise = new Promise<NostrEvent>((resolve, reject) => {
    let subscription: Subscription | undefined;
    const timer = window.setTimeout(() => { subscription?.unsubscribe(); reject(new Error("The NIP-47 wallet did not respond in time.")); }, timeoutMs);
    cancelResponse = () => { window.clearTimeout(timer); subscription?.unsubscribe(); };
    subscription = pool.subscription(connection.relays, { kinds: [23_195], authors: [connection.walletPubkey], "#p": [clientPubkey], "#e": [request.id], since: request.created_at - 5 }, { reconnect: 1, resubscribe: false }).subscribe({
      next: (event) => {
        if (event.kind !== 23_195 || event.pubkey !== connection.walletPubkey ||
          !event.tags.some(([k, v]) => k === "e" && v === request.id) ||
          !event.tags.some(([k, v]) => k === "p" && v === clientPubkey) || !verifyEvent(event)) return;
        window.clearTimeout(timer);
        subscription?.unsubscribe();
        resolve(event as NostrEvent);
      },
      error: () => { window.clearTimeout(timer); reject(new Error("The NIP-47 wallet relay connection failed.")); },
    });
  });

  let response: NostrEvent;
  try {
    const publication = pool.publish(connection.relays, request).then(results => {
      if (!results.some(({ ok }) => ok)) throw new Error("No wallet relay accepted the request.");
    });
    // A valid response is sufficient even if a second relay never acknowledges publication.
    response = await Promise.race([responsePromise, publication.then(() => responsePromise)]);
  } finally { cancelResponse(); }
  let payload: { result_type?: unknown; result?: Record<string, unknown>; error?: { code?: unknown } | null };
  try { payload = JSON.parse(decryptPayload(encryption, secretKey, connection.walletPubkey, response.content)); }
  catch { throw new Error("The NIP-47 wallet returned an unreadable response."); }
  if (payload.error) {
    if (["UNAUTHORIZED", "RESTRICTED", "NOT_IMPLEMENTED"].includes(String(payload.error.code))) throw new WalletDeclined(`Wallet denied ${method}. Check your connection permissions.`);
    if (payload.error.code === "QUOTA_EXCEEDED") throw new WalletDeclined("Wallet spending limit exceeded, including fees.");
    if (payload.error.code === "INSUFFICIENT_BALANCE") throw new WalletDeclined("Insufficient wallet balance.");
    throw new Error("Wallet request failed.");
  }
  if (payload.result_type !== method || !payload.result || typeof payload.result !== "object") throw new Error("Invalid NIP-47 result.");
  return { result: payload.result, requestId: request.id };
}
