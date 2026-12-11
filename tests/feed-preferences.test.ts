import { describe, expect, it } from "vitest";
import type { NostrEvent } from "../src/types";
import { feedNotes, isReplyNote, loadShowReplies, saveShowReplies } from "../src/lib/feed-preferences";

const ROOT = "1".repeat(64);
const PARENT = "2".repeat(64);
const AUTHOR = "a".repeat(64);
let counter = 0;
const note = (tags: string[][], kind = 1): NostrEvent => ({
  id: (++counter).toString(16).padStart(64, "f"),
  pubkey: AUTHOR,
  created_at: 100 + counter,
  kind,
  tags,
  content: "note",
  sig: "b".repeat(128),
});

describe("reply detection for the home feed", () => {
  it("treats marked and positional NIP-10 references as replies", () => {
    expect(isReplyNote(note([["e", ROOT, "", "root"]]))).toBe(true);
    expect(isReplyNote(note([["e", ROOT, "", "root"], ["e", PARENT, "", "reply"]]))).toBe(true);
    expect(isReplyNote(note([["e", PARENT, "", "reply"]]))).toBe(true);
    expect(isReplyNote(note([["e", ROOT]]))).toBe(true);
    expect(isReplyNote(note([["e", ROOT], ["e", PARENT]]))).toBe(true);
    expect(isReplyNote(note([["a", `30023:${AUTHOR}:essay`, "", "root"]]))).toBe(true);
  });

  it("keeps root posts, mention-only references and pure quotes", () => {
    expect(isReplyNote(note([]))).toBe(false);
    expect(isReplyNote(note([["p", AUTHOR], ["t", "nostr"]]))).toBe(false);
    expect(isReplyNote(note([["q", ROOT, "", AUTHOR], ["p", AUTHOR]]))).toBe(false);
    expect(isReplyNote(note([["q", ROOT], ["e", ROOT, "", "mention"]]))).toBe(false);
    expect(isReplyNote(note([["e", "not-an-id"]]))).toBe(false);
    expect(isReplyNote(note([["e", ROOT, "", "root"]], 6))).toBe(false);
  });

  it("still counts a reply whose parent was never loaded", () => {
    expect(isReplyNote(note([["e", "9".repeat(64), "wss://relay.example", "reply"]]))).toBe(true);
  });

  it("filters only replies, preserving order and other notes", () => {
    const root = note([]);
    const quote = note([["q", ROOT]]);
    const reply = note([["e", ROOT, "", "root"]]);
    expect(feedNotes([root, reply, quote], true)).toEqual([root, reply, quote]);
    expect(feedNotes([root, reply, quote], false)).toEqual([root, quote]);
    expect(feedNotes([reply], false)).toEqual([]);
  });
});

describe("show replies preference", () => {
  it("defaults to showing replies and persists the choice", () => {
    const values = new Map<string, string>();
    const storage = { getItem: (key: string) => values.get(key) ?? null, setItem: (key: string, value: string) => { values.set(key, value); } };
    expect(loadShowReplies(storage)).toBe(true);
    expect(saveShowReplies(false, storage)).toBe(true);
    expect(loadShowReplies(storage)).toBe(false);
    saveShowReplies(true, storage);
    expect(loadShowReplies(storage)).toBe(true);
  });

  it("falls back safely when storage is unavailable", () => {
    expect(loadShowReplies({ getItem: () => { throw new Error("blocked"); } })).toBe(true);
    expect(saveShowReplies(false, { setItem: () => { throw new Error("blocked"); } })).toBe(false);
  });
});
