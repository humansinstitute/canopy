import { decode } from "light-bolt11-decoder";
import { bytesToHex, hexToBytes } from "nostr-tools/utils";

// Decode locally for review. The wallet remains responsible for signature validation and routing.
export function reviewInvoice(raw: string) {
  const invoice = raw.trim().replace(/^lightning:/i, "");
  if (invoice.length > 8000 || !/^lnbc[1-9]\d*[munp]?1[a-z0-9]+$/i.test(invoice)) throw new Error("Expected fixed amount mainnet invoice.");
  const { sections } = decode(invoice);
  // Decoder v3 emits the BOLT11 h tag but omits it from its declaration.
  const hashes = (sections as {name: string; value?: unknown}[]).filter(s => s.name === "description_hash");
  const descriptionHash = hashes[0]?.value;
  if (hashes.length && (hashes.length !== 1 || typeof descriptionHash !== "string" || !/^[0-9a-f]{64}$/.test(descriptionHash))) {
    throw new Error("Invalid invoice description hash.");
  }
  const amount = Number(sections.find(s => s.name === "amount")?.value);
  const hash = sections.find(s => s.name === "payment_hash")?.value;
  const timestamp = sections.find(s => s.name === "timestamp")?.value;
  const expiry = sections.find(s => s.name === "expiry")?.value ?? 3600;
  const expiresAt = ((timestamp ?? 0) + expiry) * 1000;
  if (!Number.isSafeInteger(amount) || amount <= 0 || amount % 1000 || !hash || !/^[0-9a-f]{64}$/.test(hash)
    || sections.filter(s => s.name === "payment_hash").length !== 1 || sections.filter(s => s.name === "expiry").length > 1
    || !Number.isSafeInteger(expiresAt) || expiresAt <= Date.now()) throw new Error("Invalid or expired invoice.");
  return { descriptionHash, invoice: invoice.toLowerCase(), sats: amount / 1000, hash, expiresAt, description: sections.find(s => s.name === "description")?.value };
}

export async function checkPaymentProof(preimage: string, hash: string) {
  if (!/^[0-9a-f]{64}$/i.test(preimage) || bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new Uint8Array(hexToBytes(preimage))))) !== hash) {
    throw new Error("Payment proof did not match the invoice.");
  }
}
