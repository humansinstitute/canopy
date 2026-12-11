import type { Page } from "@playwright/test";
import { finalizeEvent, generateSecretKey, getPublicKey, type EventTemplate } from "nostr-tools/pure";

/** Deterministic-enough mocked Canopy account for layout, typography and reaction checks. Nothing reaches a real relay. */
export interface DesignFixture {
  ownerPubkey: string;
  authorPubkey: string;
  noteIds: { long: string; image: string; plain: string };
  signed: EventTemplate[];
  /** Relay WebSockets and unexpected external requests the page attempted; all were blocked. Tests expect none. */
  blockedNetwork: string[];
  emojiUrl: string;
  emojiSetAddress: string;
  /** Present when installed with { replyCases: true }: notes that exercise the home feed "Show replies" switch. */
  replyCases?: { markedReply: string; legacyReply: string; unknownParentReply: string; quote: string };
}

export interface DesignFixtureOptions {
  /** Adds a legacy positional reply, a reply to an unknown note and a pure quote to the followed feed. */
  replyCases?: boolean;
  /** Seeds only replies from followed authors (plus the contact list and profiles), for the all-filtered state. */
  repliesOnly?: boolean;
}

const svg = (fill: string, w = 800, h = 500) => `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}"><rect width="${w}" height="${h}" fill="${fill}"/><circle cx="${w * 0.7}" cy="${h * 0.35}" r="${h * 0.18}" fill="#fe7141" opacity=".8"/></svg>`;

export async function installDesignFixture(page: Page, options: DesignFixtureOptions = {}): Promise<DesignFixture> {
  const ownerSecret = generateSecretKey();
  const ownerPubkey = getPublicKey(ownerSecret);
  const authorSecret = generateSecretKey();
  const authorPubkey = getPublicKey(authorSecret);
  const friendSecret = generateSecretKey();
  const friendPubkey = getPublicKey(friendSecret);
  const mutedSecret = generateSecretKey();
  const mutedPubkey = getPublicKey(mutedSecret);
  const emojiAuthorSecret = generateSecretKey();
  const emojiAuthorPubkey = getPublicKey(emojiAuthorSecret);
  const now = Math.floor(Date.now() / 1000);
  const emojiUrl = "https://emoji.example/canopy.png";
  const emojiSetAddress = `30030:${emojiAuthorPubkey}:canopy-pack`;

  const ownNote = finalizeEvent({ kind: 1, created_at: now - 1_000, tags: [], content: "My own note about the redesign." }, ownerSecret);
  const long = finalizeEvent({ kind: 1, created_at: now - 300, tags: [], content: `Morning from the canopy. ${"Long notes should wrap gracefully and stay readable at every type size. ".repeat(7)}https://example.org/article` }, authorSecret);
  const image = finalizeEvent({ kind: 1, created_at: now - 200, tags: [], content: "Two frames from the ridge walk today https://cdn.example/a.jpg https://cdn.example/b.jpg" }, friendSecret);
  const plain = finalizeEvent({ kind: 1, created_at: now - 100, tags: [["t", "nostr"], ["emoji", "canopy", emojiUrl]], content: "Short and sweet: is anyone else trying custom emoji reactions? :canopy:" }, authorSecret);
  const events = [
    finalizeEvent({ kind: 3, created_at: now - 900, tags: [["p", authorPubkey], ["p", friendPubkey], ["p", mutedPubkey]], content: "" }, ownerSecret),
    finalizeEvent({ kind: 10000, created_at: now - 899, tags: [["p", mutedPubkey]], content: "" }, ownerSecret),
    finalizeEvent({ kind: 1, created_at: now - 50, tags: [], content: "A note from a muted account" }, mutedSecret),
    finalizeEvent({ kind: 1, created_at: now - 40, tags: [["content-warning", "Spoilers for the finale"]], content: "The twist is that the canopy was the friends we made." }, friendSecret),
    finalizeEvent({ kind: 10002, created_at: now - 899, tags: [["r", "wss://relay.one"], ["r", "wss://relay.two"]], content: "" }, ownerSecret),
    finalizeEvent({ kind: 0, created_at: now - 800, tags: [], content: JSON.stringify({ display_name: "Pete Canopy", about: "Testing the redesign.", lud16: "pete@example.com" }) }, ownerSecret),
    finalizeEvent({ kind: 0, created_at: now - 800, tags: [], content: JSON.stringify({ display_name: "Andy With A Rather Long Display Name", about: "Kit author.", lud16: "andy@example.com" }) }, authorSecret),
    finalizeEvent({ kind: 0, created_at: now - 800, tags: [], content: JSON.stringify({ display_name: "Rick", lud16: "rick@example.com" }) }, friendSecret),
    finalizeEvent({ kind: 30030, created_at: now - 700, tags: [["d", "canopy-pack"], ["title", "Canopy pack"], ["emoji", "canopy", emojiUrl], ["emoji", "sunset", "https://emoji.example/sunset.png"]], content: "" }, emojiAuthorSecret),
    finalizeEvent({ kind: 10030, created_at: now - 690, tags: [["emoji", "wave_hi", "https://emoji.example/wave.png"], ["a", emojiSetAddress]], content: "" }, ownerSecret),
    long, image, plain, ownNote,
    finalizeEvent({ kind: 7, created_at: now - 30, tags: [["e", ownNote.id], ["p", ownerPubkey], ["k", "1"], ["emoji", "canopy", emojiUrl]], content: ":canopy:" }, friendSecret),
    finalizeEvent({ kind: 7, created_at: now - 29, tags: [["e", ownNote.id], ["p", ownerPubkey], ["k", "1"]], content: "-" }, authorSecret),
    finalizeEvent({ kind: 7, created_at: now - 90, tags: [["e", long.id], ["p", authorPubkey], ["k", "1"]], content: "🔥" }, friendSecret),
    finalizeEvent({ kind: 7, created_at: now - 80, tags: [["e", long.id], ["p", authorPubkey], ["k", "1"]], content: "+" }, emojiAuthorSecret),
    finalizeEvent({ kind: 7, created_at: now - 70, tags: [["e", plain.id], ["p", authorPubkey], ["k", "1"], ["emoji", "canopy", emojiUrl]], content: ":canopy:" }, friendSecret),
    finalizeEvent({ kind: 1, created_at: now - 60, tags: [["e", long.id, "", "root"], ["p", authorPubkey], ["p", ownerPubkey]], content: "Replying with a thought on that long note." }, friendSecret),
  ];
  const markedReply = events.at(-1)!;
  const legacyReply = finalizeEvent({ kind: 1, created_at: now - 20, tags: [["e", plain.id], ["p", authorPubkey]], content: "Legacy positional reply to the short note." }, friendSecret);
  const unknownParentReply = finalizeEvent({ kind: 1, created_at: now - 15, tags: [["e", "9".repeat(64), "", "reply"]], content: "Reply to a note this device has never loaded." }, authorSecret);
  const quote = finalizeEvent({ kind: 1, created_at: now - 10, tags: [["q", long.id, "", authorPubkey], ["p", authorPubkey]], content: "Quoting this one, worth a read." }, friendSecret);
  if (options.replyCases) events.push(legacyReply, unknownParentReply, quote);
  if (options.repliesOnly) events.splice(0, events.length, ...events.filter((event) => event.kind !== 1 || event === markedReply), legacyReply, unknownParentReply);
  const signed: EventTemplate[] = [];
  const blockedNetwork: string[] = [];
  // Isolation first: no relay socket or unknown host is reachable, even if a code path ignored the mock flag.
  // Routes registered later (the fixture hosts below) take precedence over this catch-all.
  await page.routeWebSocket(/.*/, (socket) => { blockedNetwork.push(socket.url()); void socket.close(); });
  await page.route(/^https?:\/\/(?!127\.0\.0\.1|localhost)/, (route) => { blockedNetwork.push(route.request().url()); return route.abort(); });
  await page.exposeFunction("signDesignEvent", (template: EventTemplate) => { signed.push(template); return finalizeEvent(template, ownerSecret); });
  await page.addInitScript(({ pubkey, seeded }) => {
    window.__CANOPY_MOCK__ = true;
    window.__CANOPY_EVENTS__ = seeded;
    window.__CANOPY_MOCK_PUBLISH_DELAY__ = 50;
    window.nostr = {
      getPublicKey: async () => pubkey,
      getRelays: async () => ({ "wss://relay.one": { read: true, write: true } }),
      signEvent: (template) => (window as unknown as { signDesignEvent(t: EventTemplate): Promise<never> }).signDesignEvent(template),
    };
  }, { pubkey: ownerPubkey, seeded: events });
  await page.route("https://cdn.example/a.jpg", (route) => route.fulfill({ status: 200, contentType: "image/svg+xml", body: svg("#2b2550") }));
  await page.route("https://cdn.example/b.jpg", (route) => route.fulfill({ status: 200, contentType: "image/svg+xml", body: svg("#1a2a4a", 600, 800) }));
  await page.route("https://emoji.example/**", (route) => route.fulfill({ status: 200, contentType: "image/svg+xml", body: '<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64"><circle cx="32" cy="32" r="28" fill="#cdabfe"/><path d="M14 40 32 14l18 26Z" fill="#fe7141"/></svg>' }));
  return {
    ownerPubkey, authorPubkey, noteIds: { long: long.id, image: image.id, plain: plain.id }, signed, blockedNetwork, emojiUrl, emojiSetAddress,
    ...(options.replyCases || options.repliesOnly ? { replyCases: { markedReply: markedReply.id, legacyReply: legacyReply.id, unknownParentReply: unknownParentReply.id, quote: quote.id } } : {}),
  };
}

export async function signIn(page: Page): Promise<void> {
  await page.goto("/");
  await page.getByRole("button", { name: "Continue with Nostr" }).click();
  await page.getByTestId("event-card").first().waitFor();
}
