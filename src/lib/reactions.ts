import { ReactionFactory } from "applesauce-common/factories";
import type { RelayPool } from "applesauce-relay";
import type { NostrEvent } from "../types";
import { getAccountProvider } from "./session";
import { publishUntilAccepted } from "./relay-publish";
import type { InteractionSummary } from "./interactions";
import { safeHttpUrl } from "./content";

/*
 * Reactions follow NIP-25 (kind 7) with NIP-30 custom emoji and NIP-51 emoji lists (kind 10030) and sets (kind 30030).
 * - "+" or "" is a like, "-" a dislike; any other emoji is shown as itself, not counted as a like.
 * - A custom emoji reaction carries exactly one ":shortcode:" and one ["emoji", shortcode, url, set-address?] tag.
 * - The "e" tag SHOULD carry a relay hint and the reacted event's author; "p" and "k" tags are included.
 */

export type ReactionChoice =
  | { kind: "unicode"; content: string }
  | { kind: "custom"; shortcode: string; url: string; address?: string };

export interface CustomEmoji {
  shortcode: string;
  url: string;
  /** NIP-30 4th element: the kind 30030 set coordinate the emoji belongs to. */
  address?: string;
}

export interface ReactionGroup {
  key: string;
  /** Display-only: a ":shortcode:" without a usable HTTPS emoji tag. Shown as text, never re-published. */
  readOnly?: boolean;
  /** The content to publish when someone taps the group to add the same reaction. */
  choice: ReactionChoice;
  label: string;
  count: number;
  mine: boolean;
}

const SHORTCODE = /^[A-Za-z0-9_-]+$/;
const PICTOGRAPHIC = /\p{Extended_Pictographic}|\p{Regional_Indicator}|[#*0-9]️?⃣/u;
const COORDINATE = /^30030:[0-9a-f]{64}:.+$/;

export function isValidShortcode(shortcode: string): boolean {
  return SHORTCODE.test(shortcode);
}

/** True when the input is exactly one emoji grapheme (any Unicode emoji, including ZWJ sequences, flags and keycaps). */
export function isSingleEmoji(input: string): boolean {
  const value = input.trim();
  if (!value || value.length > 64) return false;
  const graphemes = [...new Intl.Segmenter(undefined, { granularity: "grapheme" }).segment(value)];
  return graphemes.length === 1 && PICTOGRAPHIC.test(value);
}

export function reactionContent(choice: ReactionChoice): string {
  return choice.kind === "unicode" ? choice.content : `:${choice.shortcode}:`;
}

export function validateReactionChoice(choice: ReactionChoice): ReactionChoice {
  if (choice.kind === "unicode") {
    if (choice.content === "+" || choice.content === "-" || isSingleEmoji(choice.content)) return { kind: "unicode", content: choice.content.trim() };
    throw new Error("Choose a single emoji to react with.");
  }
  if (!isValidShortcode(choice.shortcode)) throw new Error("Custom emoji names may only use letters, numbers, hyphens and underscores.");
  const url = safeHttpUrl(choice.url);
  if (!url || !url.startsWith("https:")) throw new Error("Custom emoji images must use HTTPS.");
  return { kind: "custom", shortcode: choice.shortcode, url, ...(choice.address && COORDINATE.test(choice.address) ? { address: choice.address } : {}) };
}

/** Adds NIP-25 relay and author hints to the reacted event's "e" tag, and a relay hint to its "p" tag. */
export function withReactionHints(tags: string[][], target: NostrEvent, relayHint?: string): string[][] {
  return tags.map((tag) => {
    if (tag[0] === "e" && tag[1] === target.id) return ["e", target.id, tag[2] || relayHint || "", target.pubkey];
    if (tag[0] === "p" && tag[1] === target.pubkey && relayHint && !tag[2]) return ["p", target.pubkey, relayHint];
    return tag;
  });
}

export function buildReaction(target: NostrEvent, choice: ReactionChoice, relayHint?: string) {
  const valid = validateReactionChoice(choice);
  const emoji = valid.kind === "unicode"
    ? valid.content
    : { shortcode: valid.shortcode, url: valid.url, ...(valid.address ? { address: parseCoordinate(valid.address) } : {}) };
  return ReactionFactory.create(target, emoji).modifyPublicTags((tags) => withReactionHints(tags, target, relayHint));
}

export async function reactToNote(
  target: NostrEvent,
  choice: ReactionChoice,
  relays: string[],
  pool: Pick<RelayPool, "publish">,
  relayHint?: string,
): Promise<InteractionSummary> {
  const event = await buildReaction(target, choice, relayHint).sign(getAccountProvider());
  const results = await publishUntilAccepted(pool, relays, event);
  const accepted = results.filter(({ ok }) => ok).map(({ from }) => from);
  const rejected = results.filter(({ ok }) => !ok).map(({ from, message }) => ({ relay: from, reason: message || "Relay rejected the event" }));
  return { event, accepted, rejected, status: accepted.length === 0 ? "failed" : rejected.length ? "partial" : "success" };
}

function parseCoordinate(address: string) {
  const [kind, pubkey, ...identifier] = address.split(":");
  return { kind: Number(kind), pubkey: pubkey!, identifier: identifier.join(":") };
}

/** Reads the reaction a kind 7 event expresses, resolving its custom emoji from the event's own tags. */
export function reactionChoiceOf(event: NostrEvent): ReactionChoice | undefined {
  const content = event.content.trim();
  if (content === "" || content === "+") return { kind: "unicode", content: "+" };
  if (content === "-") return { kind: "unicode", content: "-" };
  const shortcode = /^:([A-Za-z0-9_-]+):$/.exec(content)?.[1];
  if (shortcode) {
    const tag = event.tags.find((candidate) => candidate[0] === "emoji" && candidate[1] === shortcode && candidate[2]);
    const url = tag ? safeHttpUrl(tag[2]!) : null;
    // Same policy as sending and note text: only HTTPS images render; anything else falls back to visible text.
    return url?.startsWith("https:") ? { kind: "custom", shortcode, url, ...(tag?.[3] && COORDINATE.test(tag[3]) ? { address: tag[3] } : {}) } : undefined;
  }
  return isSingleEmoji(content) ? { kind: "unicode", content } : undefined;
}

export function reactionKey(choice: ReactionChoice): string {
  return choice.kind === "unicode" ? choice.content : `:${choice.shortcode}:${choice.url}`;
}

export function reactionLabel(choice: ReactionChoice): string {
  if (choice.kind === "custom") return `:${choice.shortcode}:`;
  if (choice.content === "+") return "Like";
  if (choice.content === "-") return "Dislike";
  return choice.content;
}

/** Groups reactions to one note: one vote per person per reaction, likes first, then by count. */
export function summarizeReactions(reactions: NostrEvent[], targetId: string, viewer?: string): ReactionGroup[] {
  const groups = new Map<string, ReactionGroup & { people: Set<string> }>();
  for (const event of reactions) {
    if (event.kind !== 7) continue;
    const eTags = event.tags.filter((tag) => tag[0] === "e");
    if (eTags.at(-1)?.[1] !== targetId) continue;
    const parsed = reactionChoiceOf(event);
    const unresolved = parsed ? undefined : /^:[A-Za-z0-9_-]+:$/.exec(event.content.trim())?.[0];
    if (!parsed && !unresolved) continue;
    const choice: ReactionChoice = parsed ?? { kind: "unicode", content: unresolved! };
    const key = parsed ? reactionKey(parsed) : `text:${unresolved}`;
    const group = groups.get(key) ?? { key, choice, label: parsed ? reactionLabel(parsed) : unresolved!, count: 0, mine: false, people: new Set<string>(), ...(parsed ? {} : { readOnly: true }) };
    if (group.people.has(event.pubkey)) continue;
    group.people.add(event.pubkey);
    group.count += 1;
    if (event.pubkey === viewer) group.mine = true;
    groups.set(key, group);
  }
  return [...groups.values()]
    .map(({ people: _people, ...group }) => group)
    .sort((a, b) => Number(b.key === "+") - Number(a.key === "+") || b.count - a.count || a.key.localeCompare(b.key));
}

/** Collects custom emoji from a NIP-51 kind 10030 list and the kind 30030 sets it references (public tags only). */
export function emojiLibraryFrom(list: NostrEvent | undefined, sets: NostrEvent[]): CustomEmoji[] {
  const seen = new Set<string>();
  const out: CustomEmoji[] = [];
  const add = (tag: string[], address?: string) => {
    const [, shortcode, rawUrl] = tag;
    if (!shortcode || !rawUrl || !isValidShortcode(shortcode) || seen.has(shortcode)) return;
    const url = safeHttpUrl(rawUrl);
    if (!url?.startsWith("https:")) return;
    seen.add(shortcode);
    const setAddress = address ?? (tag[3] && COORDINATE.test(tag[3]) ? tag[3] : undefined);
    out.push({ shortcode, url, ...(setAddress ? { address: setAddress } : {}) });
  };
  if (list?.kind === 10030) for (const tag of list.tags) if (tag[0] === "emoji") add(tag);
  const wanted = new Set(list?.kind === 10030 ? list.tags.filter((tag) => tag[0] === "a" && tag[1] && COORDINATE.test(tag[1])).map((tag) => tag[1]!) : []);
  for (const set of sets) {
    if (set.kind !== 30030) continue;
    const address = `30030:${set.pubkey}:${set.tags.find((tag) => tag[0] === "d")?.[1] ?? ""}`;
    if (!wanted.has(address)) continue;
    for (const tag of set.tags) if (tag[0] === "emoji") add(tag, address);
  }
  return out;
}

/** The kind 30030 set coordinates a kind 10030 list points to. */
export function emojiSetAddresses(list: NostrEvent | undefined): { kind: number; pubkey: string; identifier: string }[] {
  if (list?.kind !== 10030) return [];
  return list.tags.filter((tag) => tag[0] === "a" && tag[1] && COORDINATE.test(tag[1])).slice(0, 20).map((tag) => parseCoordinate(tag[1]!));
}

/** Splits text on NIP-30 ":shortcode:" occurrences that have a matching "emoji" tag on the same event. */
export function emojifyText(text: string, tags: string[][]): Array<string | CustomEmoji> {
  const emoji = new Map<string, CustomEmoji>();
  for (const tag of tags) {
    if (tag[0] !== "emoji" || !tag[1] || !tag[2] || !isValidShortcode(tag[1])) continue;
    const url = safeHttpUrl(tag[2]);
    if (url?.startsWith("https:")) emoji.set(tag[1], { shortcode: tag[1], url });
  }
  if (!emoji.size) return [text];
  const parts: Array<string | CustomEmoji> = [];
  let cursor = 0;
  for (const match of text.matchAll(/:([A-Za-z0-9_-]+):/g)) {
    const found = emoji.get(match[1]!);
    if (!found) continue;
    if (match.index > cursor) parts.push(text.slice(cursor, match.index));
    parts.push(found);
    cursor = match.index + match[0].length;
  }
  if (cursor < text.length) parts.push(text.slice(cursor));
  return parts;
}

const RECENT_KEY = "canopy.recentReactions.v1";

export function loadRecentReactions(): ReactionChoice[] {
  try {
    const parsed = JSON.parse(localStorage.getItem(RECENT_KEY) || "[]") as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.flatMap((item) => { try { return [validateReactionChoice(item as ReactionChoice)]; } catch { return []; } }).slice(0, 16);
  } catch { return []; }
}

export function rememberReaction(choice: ReactionChoice): void {
  try {
    const next = [choice, ...loadRecentReactions().filter((item) => reactionKey(item) !== reactionKey(choice))].slice(0, 16);
    localStorage.setItem(RECENT_KEY, JSON.stringify(next));
  } catch { /* Recent reactions are a convenience; storage failure is harmless. */ }
}
