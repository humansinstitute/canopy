/// <reference types="node" />
import { bech32 } from "@scure/base";
import { createHash } from "node:crypto";

export const testPreimage = "33".repeat(32);

// Synthetic invoices for review tests. Signature verification belongs to the wallet.
export function boundInvoice(description: string, sats = 21, age = 0) {
  const seconds = Math.floor(Date.now() / 1000) - age;
  const words = Array.from({ length: 7 }, (_, i) => Math.floor(seconds / 32 ** (6 - i)) % 32);
  const hash = (data: string | Buffer) => bech32.toWords(new Uint8Array(createHash("sha256").update(data).digest()));
  return bech32.encode("lnbc" + sats * 10 + "n", [
    ...words, 1, 1, 20, ...hash(Buffer.from(testPreimage, "hex")),
    23, 1, 20, ...hash(description), ...Array(104).fill(0),
  ], false);
}
