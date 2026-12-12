// @vitest-environment jsdom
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
afterEach(() => { cleanup(); localStorage.clear(); vi.clearAllMocks(); });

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
