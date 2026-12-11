import { createContext, useContext, useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import type { NostrEvent } from "../types";
import { EMOJI_LIBRARY, searchEmoji } from "../lib/composer";
import { emojiLibraryFrom, emojiSetAddresses, isSingleEmoji, loadRecentReactions, reactionKey, summarizeReactions, type CustomEmoji, type ReactionChoice, type ReactionGroup } from "../lib/reactions";
import { subscribeEmojiLibrary, subscribeReactions, watchReactions } from "../lib/nostr";

interface ReactionEnvironment {
  viewer?: string;
  customEmoji: CustomEmoji[];
}

const ReactionContext = createContext<ReactionEnvironment>({ customEmoji: [] });

/** Supplies the signed-in viewer and their NIP-51 custom emoji (kind 10030 plus referenced kind 30030 sets). */
export function ReactionProvider({ viewer, readRelays, connectRelays, children }: { viewer?: string; readRelays: string[]; connectRelays: boolean; children: ReactNode }) {
  const [customEmoji, setCustomEmoji] = useState<CustomEmoji[]>([]);
  useEffect(() => {
    setCustomEmoji([]);
    if (!viewer) return;
    const subscription = subscribeEmojiLibrary(viewer, readRelays, (list, sets) => setCustomEmoji(emojiLibraryFrom(list, sets)), emojiSetAddresses, connectRelays);
    return () => subscription.unsubscribe();
  }, [viewer, readRelays, connectRelays]);
  const value = useMemo(() => ({ viewer, customEmoji }), [viewer, customEmoji]);
  return <ReactionContext.Provider value={value}>{children}</ReactionContext.Provider>;
}

export function useReactionEnvironment(): ReactionEnvironment {
  return useContext(ReactionContext);
}

/** Reaction groups for one note, fetched in relay batches and kept live from the shared store. */
export function useReactionGroups(event: NostrEvent, readRelays: string[], connectRelays: boolean): ReactionGroup[] {
  const { viewer } = useReactionEnvironment();
  const [reactions, setReactions] = useState<NostrEvent[]>([]);
  useEffect(() => {
    const subscription = subscribeReactions(event.id, setReactions);
    const unwatch = watchReactions(event.id, readRelays, connectRelays);
    return () => { subscription.unsubscribe(); unwatch(); };
  }, [event.id, readRelays, connectRelays]);
  return useMemo(() => summarizeReactions(reactions, event.id, viewer), [reactions, event.id, viewer]);
}

export function ReactionGlyph({ choice }: { choice: ReactionChoice }) {
  if (choice.kind === "custom") return <img className="custom-emoji" src={choice.url} alt={`:${choice.shortcode}:`} loading="lazy" decoding="async" />;
  if (choice.content === "+") return <svg className="reaction-heart" viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8l1.1 1.1L12 21l7.8-7.5 1.1-1.1a5.5 5.5 0 0 0-.1-7.8Z" /></svg>;
  if (choice.content === "-") return <span aria-hidden="true">👎</span>;
  if (choice.content.startsWith(":")) return <span className="emoji-shortcode" aria-hidden="true">{choice.content}</span>;
  return <span className="unicode-emoji" aria-hidden="true">{choice.content}</span>;
}

function chipLabel(group: ReactionGroup): string {
  if (group.readOnly) return `${group.count} ${group.label} (custom emoji image unavailable)`;
  const what = group.choice.kind === "custom" ? `custom emoji ${group.label}` : group.label === "Like" ? "likes" : group.label === "Dislike" ? "dislikes" : group.label;
  return `${group.count} ${what}${group.mine ? ", including yours" : ""}. React with the same`;
}

export function ReactionSummary({ groups, disabled, onReact }: { groups: ReactionGroup[]; disabled: boolean; onReact(choice: ReactionChoice): void }) {
  const [expanded, setExpanded] = useState(false);
  if (!groups.length) return null;
  const visible = expanded ? groups : groups.slice(0, 6);
  return <div className="reaction-summary" role="group" aria-label="Reactions">
    {visible.map((group) => <button key={group.key} type="button" className={`reaction-chip${group.mine ? " is-mine" : ""}`} aria-pressed={group.mine} aria-label={chipLabel(group)} title={group.label} disabled={disabled || group.mine || group.readOnly} onClick={() => onReact(group.choice)}>
      <span className="chip-face"><ReactionGlyph choice={group.choice} /><span>{group.count}</span></span>
    </button>)}
    {groups.length > 6 && <button type="button" className="reaction-chip reaction-more" onClick={() => setExpanded((value) => !value)} aria-expanded={expanded}><span className="chip-face">{expanded ? "Fewer" : `+${groups.length - 6}`}</span></button>}
  </div>;
}

const QUICK = ["🤙", "🔥", "😂", "🫡", "👀", "🧡", "⚡", "-"];

/** Moves focus between grid buttons with the arrow keys, Home and End (WAI-ARIA grid-style roving focus). */
function handleGridKeys(event: React.KeyboardEvent<HTMLElement>) {
  const keys = ["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Home", "End"];
  if (!keys.includes(event.key)) return;
  const buttons = [...event.currentTarget.querySelectorAll<HTMLButtonElement>("button:not(:disabled)")];
  const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
  if (index < 0) return;
  event.preventDefault();
  const top = buttons[0]!.offsetTop;
  const firstRowEnd = buttons.findIndex((button) => button.offsetTop !== top);
  const columns = firstRowEnd === -1 ? buttons.length : firstRowEnd;
  const next = event.key === "ArrowLeft" ? index - 1 : event.key === "ArrowRight" ? index + 1 : event.key === "ArrowUp" ? index - columns : event.key === "ArrowDown" ? index + columns : event.key === "Home" ? 0 : buttons.length - 1;
  buttons[Math.min(buttons.length - 1, Math.max(0, next))]?.focus();
}

export function ReactionPicker({ anchor, onPick, onClose }: { anchor: HTMLElement; onPick(choice: ReactionChoice): void; onClose(): void }) {
  const { customEmoji } = useReactionEnvironment();
  const [query, setQuery] = useState("");
  const [freeform, setFreeform] = useState("");
  const [freeformError, setFreeformError] = useState<string>();
  const [position, setPosition] = useState<{ top: number; left: number; sheet: boolean }>();
  const popover = useRef<HTMLDivElement>(null);
  const search = useRef<HTMLInputElement>(null);
  const titleId = useId();
  const recent = useMemo(() => loadRecentReactions().filter((choice) => choice.kind === "unicode" ? choice.content !== "+" && choice.content !== "-" : true), []);
  const needle = query.trim().toLowerCase().replace(/^:|:$/g, "");
  const library = useMemo(() => (needle ? searchEmoji(needle, 200) : EMOJI_LIBRARY).filter(({ emoji }) => isSingleEmoji(emoji)), [needle]);
  const custom = useMemo(() => customEmoji.filter((emoji) => !needle || emoji.shortcode.toLowerCase().includes(needle)), [customEmoji, needle]);
  // Keep the standard NIP-25 dislike available even when personal recents replace the quick emoji.
  const quick: ReactionChoice[] = recent.length >= 4
    ? [...recent.slice(0, 7), { kind: "unicode", content: "-" }]
    : QUICK.map((content) => ({ kind: "unicode", content }));

  useLayoutEffect(() => {
    const place = () => {
      const sheet = window.innerWidth < 560;
      const rect = anchor.getBoundingClientRect();
      const box = popover.current?.getBoundingClientRect();
      const width = box?.width ?? 352;
      const height = box?.height ?? 420;
      const left = Math.min(window.innerWidth - width - 8, Math.max(8, rect.right - width));
      const below = rect.bottom + 8;
      const top = below + height > window.innerHeight - 8 ? Math.max(8, rect.top - height - 8) : below;
      setPosition({ top, left, sheet });
    };
    place();
    window.addEventListener("resize", place);
    window.addEventListener("scroll", place, true);
    return () => { window.removeEventListener("resize", place); window.removeEventListener("scroll", place, true); };
  }, [anchor]);

  // Focus only once positioned: the popover stays visibility:hidden until then, and hidden elements can't take focus.
  const focused = useRef(false);
  useEffect(() => {
    if (!position || focused.current) return;
    focused.current = true;
    search.current?.focus({ preventScroll: true });
  }, [position]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); onClose(); anchor.focus(); return; }
      if (event.key !== "Tab" || !popover.current) return;
      const focusable = [...popover.current.querySelectorAll<HTMLElement>("button:not(:disabled), input")];
      const first = focusable[0], last = focusable.at(-1);
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); }
    };
    const onPointer = (event: PointerEvent) => {
      if (popover.current?.contains(event.target as Node) || anchor.contains(event.target as Node)) return;
      onClose();
    };
    window.addEventListener("keydown", onKey, true);
    window.addEventListener("pointerdown", onPointer, true);
    return () => { window.removeEventListener("keydown", onKey, true); window.removeEventListener("pointerdown", onPointer, true); };
  }, [anchor, onClose]);

  function pick(choice: ReactionChoice) {
    onPick(choice);
    onClose();
    anchor.focus();
  }

  function submitFreeform(event: React.FormEvent) {
    event.preventDefault();
    if (!isSingleEmoji(freeform)) { setFreeformError("Enter one emoji, for example 🦩 or 🇦🇺."); return; }
    pick({ kind: "unicode", content: freeform.trim() });
  }

  const style = position && !position.sheet ? { top: position.top, left: position.left } : undefined;
  return createPortal(<>
    {position?.sheet && <div className="reaction-scrim" aria-hidden="true" />}
    <div ref={popover} className={`reaction-popover${position?.sheet ? " is-sheet" : ""}`} style={style} role="dialog" aria-modal="false" aria-labelledby={titleId} data-ready={position ? "true" : "false"}>
      <div className="reaction-popover-head">
        <h2 id={titleId}>Choose a reaction</h2>
        <button type="button" className="icon-button" onClick={() => { onClose(); anchor.focus(); }} aria-label="Close reactions">×</button>
      </div>
      <input ref={search} type="search" className="reaction-search" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Search emoji" aria-label="Search emoji" />
      <div className="reaction-scroll">
        {!needle && <section aria-label={recent.length >= 4 ? "Recently used" : "Quick reactions"}>
          <h3>{recent.length >= 4 ? "Recently used" : "Quick reactions"}</h3>
          <div className="reaction-grid reaction-grid--quick" onKeyDown={handleGridKeys}>
            {quick.map((choice) => <button type="button" key={reactionKey(choice)} onClick={() => pick(choice)} title={choice.kind === "unicode" && choice.content === "-" ? "Dislike" : undefined} aria-label={choice.kind === "unicode" && choice.content === "-" ? "React with a dislike" : `React with ${choice.kind === "custom" ? `:${choice.shortcode}:` : choice.content}`}><ReactionGlyph choice={choice} /></button>)}
          </div>
        </section>}
        {custom.length > 0 && <section aria-label="Your custom emoji">
          <h3>Your custom emoji</h3>
          <div className="reaction-grid" onKeyDown={handleGridKeys}>
            {custom.map((emoji) => <button type="button" key={emoji.shortcode} title={`:${emoji.shortcode}:`} onClick={() => pick({ kind: "custom", ...emoji })} aria-label={`React with custom emoji :${emoji.shortcode}:`}><img className="custom-emoji" src={emoji.url} alt="" loading="lazy" /></button>)}
          </div>
        </section>}
        <section aria-label="Emoji">
          <h3>{needle ? "Matching emoji" : "Emoji"}</h3>
          {library.length ? <div className="reaction-grid" onKeyDown={handleGridKeys}>
            {library.map((entry) => <button type="button" key={entry.shortcode} title={`:${entry.shortcode}:`} onClick={() => pick({ kind: "unicode", content: entry.emoji })} aria-label={`React with ${entry.shortcode.replaceAll("_", " ")}`}><span className="unicode-emoji" aria-hidden="true">{entry.emoji}</span></button>)}
          </div> : <p className="reaction-empty">No match in this list. Any emoji works below.</p>}
        </section>
        {customEmoji.length === 0 && <p className="reaction-hint">Custom emoji appear here from your Nostr emoji list (NIP-51 kind 10030).</p>}
      </div>
      <form className="reaction-freeform" onSubmit={submitFreeform}>
        <label htmlFor={`${titleId}-any`}>Any emoji</label>
        <div>
          <input id={`${titleId}-any`} value={freeform} onChange={(event) => { setFreeform(event.target.value); setFreeformError(undefined); }} placeholder="Type or paste one" autoComplete="off" spellCheck={false} aria-describedby={freeformError ? `${titleId}-any-error` : undefined} />
          <button type="submit" className="primary-button compact" disabled={!freeform.trim()}>React</button>
        </div>
        {freeformError && <p id={`${titleId}-any-error`} className="form-message is-error" role="alert">{freeformError}</p>}
      </form>
    </div>
  </>, document.body);
}
