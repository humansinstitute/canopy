import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Observable, Subject } from "rxjs";
import { ReactionLoader, type ReactionFilter } from "../src/lib/reaction-loader";

interface Call { mode: "live" | "backfill"; relays: string[]; filter: ReactionFilter; subject: Subject<unknown>; closed: boolean }

function harness(options: { ttlMs?: number } = {}) {
  const calls: Call[] = [];
  let clock = 1_000_000;
  const loader = new ReactionLoader((mode, relays, filter) => {
    const subject = new Subject<unknown>();
    const call: Call = { mode, relays, filter, subject, closed: false };
    calls.push(call);
    return new Observable((observer) => {
      const inner = subject.subscribe(observer);
      return () => { call.closed = true; inner.unsubscribe(); };
    });
  }, { debounceMs: 10, retryMs: 1_000, ttlMs: options.ttlMs ?? 60_000, now: () => clock });
  return { loader, calls, advance: (ms: number) => { clock += ms; vi.advanceTimersByTime(ms); } };
}

describe("ReactionLoader", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it("batches visible notes per relay set into one live subscription and one backfill", () => {
    const { loader, calls, advance } = harness();
    loader.watch("a", ["wss://two", "wss://one"]);
    loader.watch("b", ["wss://one", "wss://two"]);
    loader.watch("c", ["wss://other"]);
    advance(10);
    const live = calls.filter((call) => call.mode === "live");
    const backfill = calls.filter((call) => call.mode === "backfill");
    expect(live.map((call) => [call.relays, call.filter["#e"]])).toEqual([[["wss://one", "wss://two"], ["a", "b"]], [["wss://other"], ["c"]]]);
    expect(backfill.map((call) => call.filter["#e"])).toEqual([["a", "b"], ["c"]]);
    expect(live[0]!.filter.since).toBeDefined();
  });

  it("retries a failed backfill (offline) after the retry delay", () => {
    const { loader, calls, advance } = harness();
    loader.watch("a", ["wss://one"]);
    advance(10);
    calls.find((call) => call.mode === "backfill")!.subject.error(new Error("offline"));
    advance(1_000 + 10);
    const backfills = calls.filter((call) => call.mode === "backfill");
    expect(backfills).toHaveLength(2);
    expect(backfills[1]!.filter["#e"]).toEqual(["a"]);
  });

  it("does not refetch a fresh note on remount, but does after the TTL or an explicit refresh", () => {
    const { loader, calls, advance } = harness({ ttlMs: 60_000 });
    const release = loader.watch("a", ["wss://one"]);
    advance(10);
    calls.find((call) => call.mode === "backfill")!.subject.complete();
    release();
    loader.watch("a", ["wss://one"]);
    advance(10);
    expect(calls.filter((call) => call.mode === "backfill")).toHaveLength(1);
    loader.refresh();
    advance(10);
    expect(calls.filter((call) => call.mode === "backfill")).toHaveLength(2);
    advance(60_000);
    loader.watch("b", ["wss://one"]);
    advance(10);
    expect(calls.filter((call) => call.mode === "backfill").at(-1)!.filter["#e"]).toEqual(["a", "b"]);
  });

  it("fetches again for a different relay set (relay change)", () => {
    const { loader, calls, advance } = harness();
    loader.watch("a", ["wss://one"]);
    advance(10);
    loader.watch("a", ["wss://new"]);
    advance(10);
    expect(calls.filter((call) => call.mode === "backfill").map((call) => call.relays)).toEqual([["wss://one"], ["wss://new"]]);
  });

  it("reference-counts notes and closes the live subscription when nothing is visible", () => {
    const { loader, calls, advance } = harness();
    const first = loader.watch("a", ["wss://one"]);
    const second = loader.watch("a", ["wss://one"]);
    advance(10);
    const live = calls.find((call) => call.mode === "live")!;
    first();
    advance(10);
    expect(live.closed).toBe(false);
    second();
    second();
    advance(10);
    expect(live.closed).toBe(true);
    expect(calls.filter((call) => call.mode === "live")).toHaveLength(1);
  });

  it("reopens the live subscription when the visible set changes", () => {
    const { loader, calls, advance } = harness();
    loader.watch("a", ["wss://one"]);
    advance(10);
    loader.watch("b", ["wss://one"]);
    advance(10);
    const live = calls.filter((call) => call.mode === "live");
    expect(live).toHaveLength(2);
    expect(live[0]!.closed).toBe(true);
    expect(live[1]!.filter["#e"]).toEqual(["a", "b"]);
  });
});
