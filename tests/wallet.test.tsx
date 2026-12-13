// @vitest-environment jsdom
import { webcrypto } from "node:crypto";
import { boundInvoice, testPreimage } from "./payment-fixture";
import { resolveAddress } from "../src/lib/lightning-address";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { bech32 } from "@scure/base";
import { WalletPage } from "../src/components/WalletPage";
import { makeInvoiceWithNwc, payInvoiceWithNwc, saveNwcConnection } from "../src/lib/nwc";
import { reviewInvoice } from "../src/lib/wallet-invoice";
import { parseRoute, formatRoute } from "../src/lib/routes";

vi.mock("../src/lib/nwc", async (original) => ({
  ...await original<typeof import("../src/lib/nwc")>(),
  makeInvoiceWithNwc: vi.fn(),
  payInvoiceWithNwc: vi.fn(),
}));

function invoice(value = "210n", age = 0, byte = 1) {
  const seconds = Math.floor(Date.now() / 1000) - age;
  const words = Array.from({ length: 7 }, (_, i) => Math.floor(seconds / 32 ** (6 - i)) % 32);
  return bech32.encode("lnbc" + value, [...words, 1, 1, 20, ...bech32.toWords(new Uint8Array(32).fill(byte)), 13, 0, 0, ...Array(104).fill(0)], false);
}

const pubkey = "aa".repeat(32);
const connection = `nostr+walletconnect://${"bc".repeat(32)}?relay=wss%3A%2F%2Fwallet.example&secret=${"12".repeat(32)}`;
function open() {
  saveNwcConnection(pubkey, connection);
  render(<WalletPage pubkey={pubkey} connection={connection} pool={{} as never} onSettings={vi.fn()} />);
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); localStorage.clear(); vi.clearAllMocks(); });

it("round trips the private wallet route and validates fixed Lightning amounts and expiry", () => {
  expect(formatRoute(parseRoute("/wallet"))).toBe("/wallet");
  expect(reviewInvoice("lightning:" + invoice().toUpperCase()).sats).toBe(21);
  for (const bad of [invoice(""), invoice("210n", 3601), invoice("211n"), invoice() + "q"]) {
    expect(() => reviewInvoice(bad)).toThrow();
  }
});

it("shows only a matching invoice and locally generated QR", async () => {
  open();
  const expected = invoice();
  fireEvent.click(screen.getByText("Receive"));
  vi.mocked(makeInvoiceWithNwc).mockResolvedValueOnce(invoice("220n")).mockResolvedValueOnce(expected);
  fireEvent.change(screen.getByLabelText("Amount in sats"), { target: { value: "21" } });
  fireEvent.click(screen.getByText("Create invoice"));
  await screen.findByText(/Couldn’t verify/);
  expect(screen.queryByLabelText("Created invoice")).toBeNull();
  fireEvent.click(screen.getByText("Create invoice"));
  expect((await screen.findByLabelText("Created invoice") as HTMLTextAreaElement).value).toBe(expected);
  expect(document.querySelector("svg")).toBeTruthy();
  expect(screen.getByText("Copy invoice")).toBeTruthy();
  expect(document.body.textContent).not.toContain("12".repeat(32));
});

it("requires explicit confirmation and guards uncertain payments across navigation", async () => {
  const raw = invoice();
  vi.mocked(payInvoiceWithNwc).mockRejectedValueOnce(new Error("timeout"));
  function review() {
    open();
    fireEvent.click(screen.getByText("Send"));
    fireEvent.change(screen.getByLabelText("Lightning invoice"), { target: { value: raw } });
    fireEvent.click(screen.getByText("Review payment"));
  }
  review();
  expect(screen.getByText("Pay 21 sats?")).toBeTruthy();
  expect(payInvoiceWithNwc).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Confirm payment"));
  await screen.findByText(/Payment status unknown/);
  cleanup();
  review();
  expect(screen.getByText(/Already attempted/)).toBeTruthy();
  expect(payInvoiceWithNwc).toHaveBeenCalledTimes(1);
});

const metadata = JSON.stringify([["text/plain", "Café"], ["text/identifier", "alice@example.com"]]);
function provider(pr = boundInvoice(metadata), callback = "https://pay.example/pay?token=abc") {
  vi.stubGlobal("crypto", webcrypto);
  const request = vi.fn().mockResolvedValueOnce(Response.json({
    tag: "payRequest", minSendable: 1000, maxSendable: 21000, callback, metadata,
  })).mockResolvedValueOnce(Response.json({ pr }));
  vi.stubGlobal("fetch", request);
  return request;
}

it("reviews an address and amount, then pays only on confirmation with verified proof", async () => {
  const raw = boundInvoice(metadata);
  const request = provider(raw);
  vi.mocked(payInvoiceWithNwc).mockResolvedValueOnce({ preimage: testPreimage, requestId: "fixture" });
  open();
  fireEvent.click(screen.getByText("Send"));
  fireEvent.click(screen.getByText("Lightning address"));
  fireEvent.change(screen.getByLabelText("Lightning address"), { target: { value: "lightning:alice@EXAMPLE.com" } });
  fireEvent.change(screen.getByLabelText("Amount in sats"), { target: { value: "21" } });
  fireEvent.click(screen.getByText("Review payment"));
  await screen.findByText("Pay 21 sats?");
  expect(screen.getByText("alice@example.com")).toBeTruthy();
  expect(request.mock.calls.map(([url]) => String(url))).toEqual([
    "https://example.com/.well-known/lnurlp/alice", "https://pay.example/pay?token=abc&amount=21000",
  ]);
  expect(request.mock.calls[0][1]).toMatchObject({ credentials: "omit", redirect: "error" });
  expect(payInvoiceWithNwc).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Confirm payment"));
  await screen.findByText(/Paid 21 sats to alice@example.com/);
  expect(payInvoiceWithNwc).toHaveBeenCalledOnce();
  expect(vi.mocked(payInvoiceWithNwc).mock.calls[0][1]).toBe(raw);
});

it("rejects wrong amount, metadata, expired or plain invoices", async () => {
  for (const pr of [boundInvoice(metadata, 22), boundInvoice("other"), boundInvoice(metadata, 21, 4000), invoice()]) {
    provider(pr);
    await expect(resolveAddress("alice@example.com", 21)).rejects.toThrow(/verify/);
  }
});

it("stops before unsafe lookups or callbacks, address mismatches and out of range requests", async () => {
  const request = provider();
  for (const address of ["../a@example.com", "alice@127.0.0.1", "alice@a.local", "a@b@example.com"]) {
    await expect(resolveAddress(address, 21)).rejects.toThrow();
  }
  expect(request).not.toHaveBeenCalled();
  await expect(resolveAddress("alice@example.com", 22)).rejects.toThrow(/accepts/);
  expect(request).toHaveBeenCalledOnce();
  const mismatch = provider();
  await expect(resolveAddress("bob@example.com", 21)).rejects.toThrow(/different/);
  expect(mismatch).toHaveBeenCalledOnce();
  const unsafe = provider(undefined, "http://pay.example/path");
  await expect(resolveAddress("alice@example.com", 21)).rejects.toThrow(/URL/);
  expect(unsafe).toHaveBeenCalledOnce();
});

it("displays only the allowed history fields and rejects malformed amounts", async () => {
  const { transactionRows } = await import("../src/lib/nwc");
  const raw = { type: "incoming", created_at: 100, amount: 12500, fees_paid: 700, preimage: "never show", invoice: "private" };
  expect(transactionRows([raw])).toEqual([{ incoming: true, created: 100, sats: 12.5, status: "pending", fee: 0.7 }]);
  expect(transactionRows([{ ...raw, settled_at: 123 }])[0].status).toBe("settled");
  expect(transactionRows([{ ...raw, expires_at: 123 }])[0].status).toBe("expired");
  expect(transactionRows(Array(25).fill(raw))).toHaveLength(20);
  expect(() => transactionRows([{ ...raw, amount: -1 }])).toThrow();
  expect(() => transactionRows([{ ...raw, amount: "not a number" }])).toThrow();
});

it("stops camera tracks even if permission arrives after leaving Send", async () => {
  const stop = vi.fn();
  let grant!: (stream: unknown) => void;
  Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: {
    getUserMedia: () => new Promise(resolve => { grant = resolve; }),
  }});
  try {
    open();
    fireEvent.click(screen.getByText("Send"));
    fireEvent.click(screen.getByLabelText("Back to wallet"));
    grant({ getTracks: () => [{ stop }] });
    await Promise.resolve();
    expect(stop).toHaveBeenCalledOnce();
    expect(payInvoiceWithNwc).not.toHaveBeenCalled();
  } finally { Reflect.deleteProperty(navigator, "mediaDevices"); }
});
