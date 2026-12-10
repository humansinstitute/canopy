import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { finalizeEvent, generateSecretKey, getPublicKey, type EventTemplate, type NostrEvent } from "nostr-tools/pure";
import { setSessionAccount } from "../src/lib/session";
import { emojiLibraryFrom, emojiSetAddresses, emojifyText, isSingleEmoji, reactToNote, reactionChoiceOf, summarizeReactions, validateReactionChoice, withReactionHints } from "../src/lib/reactions";

const ownerSecret = generateSecretKey();
const ownerPubkey = getPublicKey(ownerSecret);
const authorSecret = generateSecretKey();
const authorPubkey = getPublicKey(authorSecret);
const note = finalizeEvent({ kind: 1, created_at: 1_700_000_000, tags: [], content: "hello" }, authorSecret);
const setAuthor = "ab".repeat(32);
const setAddress = `30030:${setAuthor}:blobs`;

function reaction(content: string, secret = authorSecret, tags: string[][] = []): NostrEvent {
  return finalizeEvent({ kind: 7, created_at: 1_700_000_100, tags: [["e", note.id], ["p", note.pubkey], ...tags], content }, secret);
}

describe("reaction rules (NIP-25 / NIP-30 / NIP-51)", () => {
  beforeEach(() => {
    setSessionAccount(ownerPubkey);
    window.nostr = { getPublicKey: async () => ownerPubkey, signEvent: async (template: EventTemplate) => finalizeEvent(template, ownerSecret) };
  });
  afterEach(() => { delete window.nostr; });

  it("accepts any single emoji grapheme and rejects text or several emoji", () => {
    for (const emoji of ["🔥", "❤️", "👍🏽", "👩‍👩‍👧", "🇦🇺", "#️⃣", "🦩"]) expect(isSingleEmoji(emoji), emoji).toBe(true);
    for (const value of ["", "a", "ok", "🔥🔥", "🔥 hi", ":fire:"]) expect(isSingleEmoji(value), value).toBe(false);
  });

  it("validates custom emoji shortcodes, HTTPS images and set coordinates", () => {
    expect(() => validateReactionChoice({ kind: "custom", shortcode: "bad code", url: "https://e.example/a.png" })).toThrow(/letters, numbers/);
    expect(() => validateReactionChoice({ kind: "custom", shortcode: "ok", url: "http://e.example/a.png" })).toThrow(/HTTPS/);
    expect(validateReactionChoice({ kind: "custom", shortcode: "ok_1-2", url: "https://e.example/a.png", address: "nonsense" })).toEqual({ kind: "custom", shortcode: "ok_1-2", url: "https://e.example/a.png" });
  });

  it("signs a Unicode reaction with e (relay + author), p and k tags", async () => {
    const published: NostrEvent[] = [];
    const result = await reactToNote(note, { kind: "unicode", content: "🤙" }, ["wss://w.example"], { publish: async (_r: string[], event: NostrEvent) => { published.push(event); return [{ from: "wss://w.example", ok: true, message: "" }]; } } as never, "wss://hint.example");
    expect(result.status).toBe("success");
    expect(result.event.kind).toBe(7);
    expect(result.event.content).toBe("🤙");
    expect(result.event.tags).toContainEqual(["e", note.id, "wss://hint.example", authorPubkey]);
    expect(result.event.tags).toContainEqual(["p", authorPubkey, "wss://hint.example"]);
    expect(result.event.tags).toContainEqual(["k", "1"]);
    expect(result.event.tags.some((tag) => tag[0] === "emoji")).toBe(false);
    expect(published).toHaveLength(1);
  });

  it("signs a custom emoji reaction with exactly one shortcode and one emoji tag", async () => {
    const result = await reactToNote(note, { kind: "custom", shortcode: "blob", url: "https://e.example/blob.png", address: setAddress }, ["wss://w.example"], { publish: async () => [{ from: "wss://w.example", ok: true, message: "" }] } as never);
    expect(result.event.content).toBe(":blob:");
    expect(result.event.tags.filter((tag) => tag[0] === "emoji")).toEqual([["emoji", "blob", "https://e.example/blob.png", setAddress]]);
    expect(result.event.tags.find((tag) => tag[0] === "e")).toEqual(["e", note.id, "", authorPubkey]);
  });

  it("keeps existing relay hints when adding author hints", () => {
    expect(withReactionHints([["e", note.id, "wss://kept.example"], ["p", note.pubkey]], note)).toEqual([["e", note.id, "wss://kept.example", note.pubkey], ["p", note.pubkey]]);
  });

  it("reads reactions: empty and + are likes, - a dislike, custom emoji resolve from the event's own tag", () => {
    expect(reactionChoiceOf(reaction(""))).toEqual({ kind: "unicode", content: "+" });
    expect(reactionChoiceOf(reaction("-"))).toEqual({ kind: "unicode", content: "-" });
    expect(reactionChoiceOf(reaction(":blob:", authorSecret, [["emoji", "blob", "https://e.example/blob.png"]]))).toEqual({ kind: "custom", shortcode: "blob", url: "https://e.example/blob.png" });
    expect(reactionChoiceOf(reaction(":blob:"))).toBeUndefined();
    expect(reactionChoiceOf(reaction(":blob:", authorSecret, [["emoji", "blob", "http://e.example/blob.png"]]))).toBeUndefined();
    expect(reactionChoiceOf(reaction("not an emoji"))).toBeUndefined();
  });

  it("summarises one vote per person per reaction, likes first, and marks the viewer's own", () => {
    const other = generateSecretKey();
    const groups = summarizeReactions([
      reaction("🔥"), reaction("🔥"), reaction("🔥", other), reaction("+", ownerSecret), reaction("", other), reaction("🔥", ownerSecret),
      finalizeEvent({ kind: 7, created_at: 1, tags: [["e", "f".repeat(64)]], content: "🔥" }, other),
    ], note.id, ownerPubkey);
    expect(groups.map(({ key, count, mine }) => ({ key, count, mine }))).toEqual([
      { key: "+", count: 2, mine: true },
      { key: "🔥", count: 3, mine: true },
    ]);
  });

  it("shows unresolvable or non-HTTPS custom emoji as read-only text groups", () => {
    const groups = summarizeReactions([reaction(":blob:", authorSecret, [["emoji", "blob", "http://e.example/blob.png"]])], note.id);
    expect(groups).toEqual([{ key: "text::blob:", choice: { kind: "unicode", content: ":blob:" }, label: ":blob:", count: 1, mine: false, readOnly: true }]);
  });

  it("builds a custom emoji library from a kind 10030 list and only the kind 30030 sets it references", () => {
    const listSecret = ownerSecret;
    const list = finalizeEvent({ kind: 10030, created_at: 1, tags: [["emoji", "wave", "https://e.example/wave.png"], ["emoji", "bad name", "https://e.example/x.png"], ["emoji", "insecure", "http://e.example/x.png"], ["a", setAddress]], content: "" }, listSecret);
    const setSecret = generateSecretKey();
    const ownSet = { ...finalizeEvent({ kind: 30030, created_at: 1, tags: [["d", "blobs"], ["emoji", "blob", "https://e.example/blob.png"], ["emoji", "wave", "https://e.example/dupe.png"]], content: "" }, setSecret) };
    const referenced = { ...ownSet, pubkey: setAuthor } as NostrEvent;
    const unreferenced = finalizeEvent({ kind: 30030, created_at: 1, tags: [["d", "other"], ["emoji", "nope", "https://e.example/nope.png"]], content: "" }, setSecret);
    expect(emojiSetAddresses(list)).toEqual([{ kind: 30030, pubkey: setAuthor, identifier: "blobs" }]);
    expect(emojiLibraryFrom(list, [referenced, unreferenced])).toEqual([
      { shortcode: "wave", url: "https://e.example/wave.png" },
      { shortcode: "blob", url: "https://e.example/blob.png", address: setAddress },
    ]);
  });

  it("emojifies only shortcodes with a matching HTTPS emoji tag", () => {
    expect(emojifyText("hi :blob: and :nope:", [["emoji", "blob", "https://e.example/blob.png"], ["emoji", "nope", "javascript:alert(1)"]])).toEqual([
      "hi ", { shortcode: "blob", url: "https://e.example/blob.png" }, " and :nope:",
    ]);
    expect(emojifyText("plain :text:", [])).toEqual(["plain :text:"]);
  });
});
