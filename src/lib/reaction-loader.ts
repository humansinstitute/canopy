import type { Observable, Subscription } from "rxjs";

/*
 * Keeps kind 7 reactions for the notes currently on screen fresh, without one subscription per card:
 * - cards register (eventId, relays) and unregister on unmount; registrations are reference-counted;
 * - each distinct relay set gets one live subscription covering its visible notes (new reactions arrive live);
 * - each note is backfilled once per TTL per relay set; a failed backfill is retried after a delay;
 * - refresh() (pull-to-refresh, relay changes) forgets backfill times and reopens live subscriptions.
 */

export interface ReactionFilter { kinds: number[]; "#e": string[]; limit?: number; since?: number }
export type ReactionSource = (mode: "live" | "backfill", relays: string[], filter: ReactionFilter) => Observable<unknown>;

export interface ReactionLoaderOptions {
  ttlMs?: number;
  debounceMs?: number;
  retryMs?: number;
  now?: () => number;
}

interface RelayGroup {
  relays: string[];
  ids: Map<string, number>;
  live?: Subscription;
  liveKey?: string;
}

const LIVE_LIMIT = 250;
const BACKFILL_CHUNK = 50;

export class ReactionLoader {
  private readonly groups = new Map<string, RelayGroup>();
  private readonly fetchedAt = new Map<string, number>();
  private readonly backfills = new Set<Subscription>();
  private timer: ReturnType<typeof setTimeout> | undefined;
  private retryTimer: ReturnType<typeof setTimeout> | undefined;
  private readonly ttlMs: number;
  private readonly debounceMs: number;
  private readonly retryMs: number;
  private readonly now: () => number;

  constructor(private readonly source: ReactionSource, options: ReactionLoaderOptions = {}) {
    this.ttlMs = options.ttlMs ?? 120_000;
    this.debounceMs = options.debounceMs ?? 250;
    this.retryMs = options.retryMs ?? 15_000;
    this.now = options.now ?? Date.now;
  }

  /** Registers interest in a note's reactions; returns the matching unregister function. */
  watch(eventId: string, relays: string[]): () => void {
    const clean = [...new Set(relays.filter(Boolean))].sort();
    if (!clean.length) return () => undefined;
    const key = clean.join(" ");
    const group = this.groups.get(key) ?? { relays: clean, ids: new Map<string, number>() };
    group.ids.set(eventId, (group.ids.get(eventId) ?? 0) + 1);
    this.groups.set(key, group);
    this.schedule();
    let released = false;
    return () => {
      if (released) return;
      released = true;
      const count = (group.ids.get(eventId) ?? 1) - 1;
      if (count > 0) group.ids.set(eventId, count);
      else group.ids.delete(eventId);
      this.schedule();
    };
  }

  /** Forget backfill times and reopen live subscriptions on the next flush. */
  refresh(): void {
    this.fetchedAt.clear();
    for (const group of this.groups.values()) {
      group.live?.unsubscribe();
      group.live = undefined;
      group.liveKey = undefined;
    }
    this.schedule();
  }

  dispose(): void {
    if (this.timer) clearTimeout(this.timer);
    if (this.retryTimer) clearTimeout(this.retryTimer);
    for (const group of this.groups.values()) group.live?.unsubscribe();
    for (const backfill of this.backfills) backfill.unsubscribe();
    this.groups.clear();
    this.backfills.clear();
  }

  private schedule(): void {
    if (this.timer) return;
    this.timer = setTimeout(() => { this.timer = undefined; this.flush(); }, this.debounceMs);
  }

  private flush(): void {
    const now = this.now();
    for (const [key, group] of this.groups) {
      const ids = [...group.ids.keys()];
      if (!ids.length) {
        group.live?.unsubscribe();
        this.groups.delete(key);
        continue;
      }
      const liveIds = ids.slice(-LIVE_LIMIT).sort();
      const liveKey = liveIds.join(",");
      if (liveKey !== group.liveKey) {
        group.live?.unsubscribe();
        group.liveKey = liveKey;
        group.live = this.source("live", group.relays, { kinds: [7], "#e": liveIds, since: Math.floor(now / 1000) - 5 }).subscribe({
          error: () => { group.liveKey = undefined; group.live = undefined; this.scheduleRetry(); },
        });
      }
      const due = ids.filter((id) => {
        const fetched = this.fetchedAt.get(`${key}|${id}`);
        return fetched === undefined || now - fetched >= this.ttlMs;
      });
      for (let index = 0; index < due.length; index += BACKFILL_CHUNK) {
        const chunk = due.slice(index, index + BACKFILL_CHUNK);
        chunk.forEach((id) => this.fetchedAt.set(`${key}|${id}`, now));
        const holder: { subscription?: Subscription } = {};
        holder.subscription = this.source("backfill", group.relays, { kinds: [7], "#e": chunk, limit: 500 }).subscribe({
          error: () => {
            chunk.forEach((id) => this.fetchedAt.delete(`${key}|${id}`));
            if (holder.subscription) this.backfills.delete(holder.subscription);
            this.scheduleRetry();
          },
          complete: () => { if (holder.subscription) this.backfills.delete(holder.subscription); },
        });
        if (!holder.subscription.closed) this.backfills.add(holder.subscription);
      }
    }
  }

  private scheduleRetry(): void {
    if (this.retryTimer) return;
    this.retryTimer = setTimeout(() => { this.retryTimer = undefined; this.schedule(); }, this.retryMs);
  }
}
