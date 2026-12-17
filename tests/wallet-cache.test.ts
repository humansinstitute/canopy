// @vitest-environment jsdom
import { webcrypto } from "node:crypto";
import { afterEach, expect, it, vi } from "vitest";
import { readSnapshot, saveSnapshot } from "../src/lib/wallet-cache";
import { changeSetting } from "../src/lib/settings-state";

afterEach(() => { localStorage.clear(); vi.unstubAllGlobals(); });

it("encrypts the last read and isolates accounts, panels and connections", async () => {
  vi.stubGlobal("crypto", webcrypto);
  const saved = { at: Date.now(), value: 12345678 };
  await saveSnapshot("alice", "private-uri", "balance", saved, () => true);
  const data = localStorage.getItem("canopy.wallet.v1.alice.balance")!;
  expect(data).toBeTruthy();
  expect(data).not.toMatch(/12345678|private-uri/);
  expect(await readSnapshot("alice", "private-uri", "balance")).toEqual(saved);
  expect(await readSnapshot("alice", "other", "balance")).toBeUndefined();
  localStorage.setItem("canopy.wallet.v1.bob.balance", data);
  localStorage.setItem("canopy.wallet.v1.alice.history", data);
  expect(await readSnapshot("bob", "private-uri", "balance")).toBeUndefined();
  expect(await readSnapshot("alice", "private-uri", "history")).toBeUndefined();
  localStorage.setItem("canopy.wallet.v1.alice.balance", "broken");
  expect(await readSnapshot("alice", "private-uri", "balance")).toBeUndefined();
});

it("clears both reads on disconnect and ignores late writes", async () => {
  vi.stubGlobal("crypto", webcrypto);
  changeSetting("alice", "nwc", "first");
  const empty = { at: Date.now(), value: [] };
  await saveSnapshot("alice", "first", "history", empty, () => true);
  await saveSnapshot("alice", "first", "balance", { at: Date.now(), value: 0 }, () => true);
  expect(await readSnapshot("alice", "first", "history")).toEqual(empty);
  changeSetting("alice", "nwc", null);
  await saveSnapshot("alice", "first", "history", empty, () => false);
  expect(await readSnapshot("alice", "first", "history")).toBeUndefined();
  expect(await readSnapshot("alice", "first", "balance")).toBeUndefined();
});
