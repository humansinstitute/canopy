import { useEffect, useState } from "react";
import { getNip10References } from "applesauce-common/helpers/threading";
import type { NostrEvent } from "../types";
import { getReplyContext } from "./threading";

/*
 * "Show replies" for the main following feed. Device-local like the display preferences: it is a reading
 * style for this browser, shared by every account, and never published or synced. Hiding replies only
 * filters what the home feed renders; the events stay in the store, cache, threads, profiles, search and
 * activity.
 */

const STORAGE_KEY = "canopy.feed.showReplies.v1";
const listeners = new Set<(showReplies: boolean) => void>();

/**
 * True when a kind 1 note is a NIP-10 reply: a marked "reply"/"root" e tag, the deprecated positional
 * e tags, or a marked a tag. Mention-marked e tags and NIP-18 q quotes alone are not replies. A reply
 * to an event Canopy has never seen is still a reply.
 */
export function isReplyNote(event: NostrEvent): boolean {
  if (event.kind !== 1) return false;
  return Boolean(getReplyContext(event) || getNip10References(event).reply?.a);
}

export function feedNotes(events: NostrEvent[], showReplies: boolean): NostrEvent[] {
  return showReplies ? events : events.filter((event) => !isReplyNote(event));
}

export function loadShowReplies(storage: Pick<Storage, "getItem"> = localStorage): boolean {
  try { return storage.getItem(STORAGE_KEY) !== "false"; }
  catch { return true; }
}

/** Saves the choice. Returns false when storage refused the write, so the UI can say it won't persist. */
export function saveShowReplies(showReplies: boolean, storage: Pick<Storage, "setItem"> = localStorage): boolean {
  listeners.forEach((listener) => listener(showReplies));
  try { storage.setItem(STORAGE_KEY, String(showReplies)); return true; }
  catch { return false; }
}

export function useShowReplies(): boolean {
  const [showReplies, setShowReplies] = useState(() => loadShowReplies());
  useEffect(() => {
    listeners.add(setShowReplies);
    return () => { listeners.delete(setShowReplies); };
  }, []);
  return showReplies;
}
