import { providerUrl, readProvider, reviewBoundInvoice } from "./lightning-address";
import { checkPaymentProof } from "./wallet-invoice";
import { WalletDeclined } from "./nwc";
import { publishUntilAccepted } from "./relay-publish";
import { NoteFactory, ShareFactory, ZapRequestFactory } from "applesauce-common/factories";
import { reactToNote } from "./reactions";
import { getAccountProvider } from "./session";
import type { NostrProvider } from "../types";
import type { RelayPool } from "applesauce-relay";
import { getZapEndpoint } from "nostr-tools/nip57";
import type { NostrEvent } from "../types";

export interface InteractionSummary {
  event: NostrEvent;
  accepted: string[];
  rejected: { relay: string; reason: string }[];
  status: "success" | "partial" | "failed";
}

export interface ZapResult {
  status: "paid" | "invoice";
  invoice: string;
  zapRequest: NostrEvent;
  paymentMethod?: "nwc" | "webln";
}

export type InvoicePayer = (invoice: string) => Promise<unknown>;

type PublishPool = Pick<RelayPool, "publish">;
type SignableFactory = { sign(signer: NostrProvider): Promise<NostrEvent> };

async function publishFactory(factory: SignableFactory, relays: string[], pool: PublishPool): Promise<InteractionSummary> {
  const event = await factory.sign(getAccountProvider());
  const results = await publishUntilAccepted(pool, relays, event);
  const accepted = results.filter(({ ok }) => ok).map(({ from }) => from);
  const rejected = results.filter(({ ok }) => !ok).map(({ from, message }) => ({ relay: from, reason: message || "Relay rejected the event" }));
  return { event, accepted, rejected, status: accepted.length === 0 ? "failed" : rejected.length ? "partial" : "success" };
}

export function validateReply(content: string): string {
  const clean = content.trim();
  if (!clean) throw new Error("Write a reply first.");
  if (clean.length > 2_800) throw new Error("Replies are limited to 2,800 characters.");
  return clean;
}

export function validateZapAmount(sats: number): number {
  if (!Number.isSafeInteger(sats) || sats < 1 || sats > 1_000_000) throw new Error("Choose a whole zap amount from 1 to 1,000,000 sats.");
  return sats;
}

/** A NIP-25 "+" like, with the same relay and author hints as other reactions. */
export function likeNote(event: NostrEvent, relays: string[], pool: PublishPool, relayHint?: string): Promise<InteractionSummary> {
  return reactToNote(event, { kind: "unicode", content: "+" }, relays, pool, relayHint);
}

export function repostNote(event: NostrEvent, relays: string[], pool: PublishPool): Promise<InteractionSummary> {
  return publishFactory(ShareFactory.share(event), relays, pool);
}

export function replyToNote(event: NostrEvent, content: string, relays: string[], pool: PublishPool, mentionedPubkeys: string[] = []): Promise<InteractionSummary> {
  let factory = NoteFactory.reply(event, validateReply(content));
  for (const pubkey of new Set(mentionedPubkeys)) factory = factory.mention(pubkey);
  return publishFactory(factory, relays, pool);
}

export async function zapNote(
  event: NostrEvent,
  profileEvent: NostrEvent | undefined,
  sats: number,
  relays: string[],
  comment = "",
  payInvoice?: InvoicePayer,
): Promise<ZapResult> {
  const signer = getAccountProvider();
  validateZapAmount(sats);
  if (!profileEvent) throw new Error("The recipient's Lightning address has not loaded yet.");
  const callback = await getZapEndpoint(profileEvent);
  if (!callback) throw new Error("This profile does not advertise a Nostr-enabled Lightning address.");
  const callbackUrl = providerUrl(callback);
  const amount = sats * 1_000;
  const zapRequest = await ZapRequestFactory.event(event, amount, relays).message(comment.trim().slice(0, 280)).sign(signer);
  callbackUrl.searchParams.set("amount", String(amount));
  const serialized = JSON.stringify(zapRequest);
  callbackUrl.searchParams.set("nostr", serialized);
  const { pr } = await readProvider(callbackUrl);
  const { invoice, hash, expiresAt } = await reviewBoundInvoice(pr, sats, serialized);
  await signer.getPublicKey();
  if (Date.now() >= expiresAt) throw new Error("Zap invoice expired.");
  if (payInvoice) {
    try {
      const result = await payInvoice(invoice);
      if (!result || typeof result !== "object" || !("preimage" in result) || typeof result.preimage !== "string") {
        throw new Error("Missing payment proof.");
      }
      await checkPaymentProof(result.preimage, hash);
    } catch (error) {
      if (error instanceof WalletDeclined) throw error;
      throw new Error("Payment status unknown. Check your wallet before retrying.");
    }
    return { status: "paid", invoice, zapRequest, paymentMethod: "nwc" };
  }
  if (window.webln) {
    await window.webln.enable();
    await window.webln.sendPayment(invoice);
    return { status: "paid", invoice, zapRequest, paymentMethod: "webln" };
  }
  return { status: "invoice", invoice, zapRequest };
}
