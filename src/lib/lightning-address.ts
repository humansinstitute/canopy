import { bytesToHex } from "nostr-tools/utils";
import { reviewInvoice } from "./wallet-invoice";

const maxBytes = 192 * 1024;
const domain = /^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{1,62}$/i;

export class AddressError extends Error {}

export function providerUrl(raw: string) {
  if (raw.length > 4096 || !/^https:\/\//i.test(raw) || /[\s\\#]/.test(raw)) throw new AddressError("Invalid Lightning provider URL.");
  const url = new URL(raw);
  if (url.username || url.password || url.port || !domain.test(url.hostname) ||
      /\.(?:localhost|local|internal|lan|onion|home\.arpa)$/.test(url.hostname)) {
    throw new AddressError("This provider requires an unsupported destination. Ask for a Lightning invoice.");
  }
  return url;
}

// Resolve in the browser without sharing cookies, referrer, wallet details or Nostr identity.
export async function readProvider(url: URL) {
  const response = await fetch(url, {
    headers: { Accept: "application/json" }, credentials: "omit", redirect: "error", cache: "no-store",
    referrerPolicy: "no-referrer", signal: AbortSignal.timeout(10_000),
  });
  if (!response.ok || !response.body || Number(response.headers.get("content-length")) > maxBytes) {
    await response.body?.cancel();
    throw new AddressError("Couldn’t retrieve payment details. Check the address and amount.");
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let size = 0, text = "";
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > maxBytes) throw new AddressError("Lightning provider response too large.");
      text += decoder.decode(value, { stream: true });
    }
  } finally { await reader.cancel(); }
  const data = JSON.parse(text + decoder.decode());
  if (!data || typeof data !== "object" || Array.isArray(data) || data.status === "ERROR") {
    throw new AddressError("The Lightning provider rejected the request. Check the address and amount.");
  }
  return data as Record<string, unknown>;
}

export function parseLightningAddress(raw: string) {
  const address = raw.trim().replace(/^lightning:/i, "").toLowerCase();
  const [name, host, extra] = address.split("@");
  if (extra !== undefined || !name || !host || name.length > 64 || host.length > 253 ||
      !/^[a-z0-9_.-]+(?:\+[a-z0-9_.-]+)?$/.test(name) || name === "." || name === ".." || !domain.test(host)) {
    throw new AddressError("Enter a Lightning address such as name@example.com.");
  }
  providerUrl(`https://${host}/.well-known/lnurlp/${name}`);
  return { name, host, address };
}

export async function resolveAddress(raw: string, sats: number) {
  const { name, host, address } = parseLightningAddress(raw);
  const amount = sats * 1000;
  if (!Number.isSafeInteger(sats) || sats < 1 || !Number.isSafeInteger(amount)) {
    throw new AddressError("Enter a positive whole number of sats.");
  }
  const info = await readProvider(providerUrl(`https://${host}/.well-known/lnurlp/${name}`));
  const { minSendable: min, maxSendable: max, metadata, callback } = info;
  if (info.tag !== "payRequest" || typeof min !== "number" || typeof max !== "number" ||
      !Number.isSafeInteger(min) || !Number.isSafeInteger(max) || min <= 0 || max < min ||
      typeof metadata !== "string" || typeof callback !== "string") throw new AddressError("Invalid Lightning payment details.");
  if (amount < min || amount > max) {
    throw new AddressError(`This address accepts ${min / 1000} to ${max / 1000} sats. Choose a whole number in that range.`);
  }
  const fields = JSON.parse(metadata);
  if (!Array.isArray(fields) || !fields.every(f => Array.isArray(f) && typeof f[0] === "string") ||
      fields.filter(f => f[0] === "text/plain").length !== 1 ||
      typeof fields.find(f => f[0] === "text/plain")[1] !== "string") throw new AddressError("Invalid Lightning metadata.");
  const untagged = name.split("+")[0] + "@" + host;
  for (const [type, value] of fields) {
    if (["text/email", "text/identifier"].includes(type) &&
        (typeof value !== "string" || ![address, untagged].includes(value.toLowerCase()))) {
      throw new AddressError("The provider returned a different Lightning address.");
    }
  }
  const url = providerUrl(callback);
  url.searchParams.set("amount", String(amount));
  const { pr } = await readProvider(url);
  return { ...await reviewBoundInvoice(pr, sats, metadata), address };
}

export async function reviewBoundInvoice(pr: unknown, sats: number, metadata: string) {
  const badInvoice = "Couldn’t verify the invoice amount, expiry or metadata. No payment sent.";
  if (typeof pr !== "string") throw new AddressError(badInvoice);
  let invoice;
  try { invoice = reviewInvoice(pr); } catch { throw new AddressError(badInvoice); }
  const hash = bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(metadata))));
  if (invoice.sats !== sats || invoice.description !== undefined || invoice.descriptionHash !== hash) {
    throw new AddressError(badInvoice);
  }
  return invoice;
}
