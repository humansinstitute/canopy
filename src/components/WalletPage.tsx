import { useEffect, useRef, useState } from "react";
import { QRCodeSVG } from "qrcode.react";
import { balanceWithNwc, loadNwcConnection, makeInvoiceWithNwc, nwcConnectionSummary, payInvoiceWithNwc, WalletDeclined } from "../lib/nwc";
import { AddressError, resolveAddress } from "../lib/lightning-address";
import { checkPaymentProof, reviewInvoice } from "../lib/wallet-invoice";

type Invoice = ReturnType<typeof reviewInvoice> & { address?: string };
type Props = {
  connection?: string;
  pubkey: string;
  pool: Parameters<typeof balanceWithNwc>[1];
  onSettings(): void;
};

// Retain the guard across route changes. Never persist invoices, preimages or connection strings here.
const attempts = new Set<string>();
// A new address lookup could create a second invoice for the same uncertain payment.
const uncertain = new Set<string>();
const duplicate = "Already attempted in this tab. Check the payment in your wallet before doing anything else.";
const invalid = "Paste an unexpired mainnet Lightning invoice with a fixed amount in whole sats.";

export function WalletPage({ connection, onSettings, pubkey, pool }: Props) {
  const [mode, setMode] = useState<"Receive" | "Send">("Receive");
  const [byAddress, setByAddress] = useState(false);
  const [address, setAddress] = useState("");
  const [addressAmount, setAddressAmount] = useState("");
  const [amount, setAmount] = useState("");
  const [text, setText] = useState("");
  const [receive, setReceive] = useState<Invoice>();
  const [review, setReview] = useState<Invoice>();
  const [balance, setBalance] = useState<number>();
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const current = useRef(connection);
  current.current = connection;

  useEffect(() => {
    setReceive(undefined); setReview(undefined); setBalance(undefined);
    setAmount(""); setText(""); setAddress(""); setAddressAmount(""); setMessage("");
  }, [connection]);

  async function run(action: "balance" | "receive" | "pay" | "resolve") {
    if (!connection || lock.current) return;
    if (loadNwcConnection(pubkey) !== connection) {
      setMessage("The saved connection changed. Reload Canopy before continuing.");
      return;
    }
    const active = () => current.current === connection;
    lock.current = true;
    setBusy(true);
    const pendingKey = action === "pay" && review?.address ? JSON.stringify([pubkey, review.address, review.sats]) : undefined;
    setMessage(action === "resolve" ? "Looking up Lightning address…" : "Waiting for wallet…");
    try {
      if (action === "resolve") {
        if (!/^[1-9]\d*$/.test(addressAmount)) { setMessage("Enter a positive whole number of sats."); return; }
        const invoice = await resolveAddress(address, Number(addressAmount));
        if (!active()) return;
        if (attempts.has(invoice.hash) || uncertain.has(JSON.stringify([pubkey, invoice.address, invoice.sats]))) {
          setMessage(duplicate); return;
        }
        setReview(invoice);
        setMessage("");
      } else if (action === "balance") {
        setBalance(undefined);
        const value = await balanceWithNwc(connection, pool);
        if (active()) { setBalance(value); setMessage(""); }
      } else if (action === "receive") {
        const sats = Number(amount);
        if (!/^[1-9]\d*$/.test(amount) || !Number.isSafeInteger(sats * 1000)) {
          setMessage("Enter a positive whole number of sats."); return;
        }
        const result = reviewInvoice(await makeInvoiceWithNwc(connection, sats, pool));
        if (result.sats !== sats) throw new Error("Amount mismatch");
        if (active()) { setReceive(result); setMessage("Invoice ready. Share it with the payer."); }
      } else {
        setReview(undefined);
        if (!review || review.expiresAt <= Date.now()) { setMessage(invalid); return; }
        if (attempts.has(review.hash) || (pendingKey && uncertain.has(pendingKey))) { setMessage(duplicate); return; }
        attempts.add(review.hash);
        if (pendingKey) uncertain.add(pendingKey);
        setBalance(undefined);
        const paid = await payInvoiceWithNwc(connection, review.invoice, pool, 60_000);
        await checkPaymentProof(paid.preimage, review.hash);
        if (pendingKey) uncertain.delete(pendingKey);
        if (active()) {
          setText(""); setAddress(""); setAddressAmount("");
          setMessage(`Paid ${review.sats.toLocaleString()} sats${review.address ? " to " + review.address : ""}.${paid.feesPaid === undefined ? "" : ` Fee ${paid.feesPaid / 1000} sats.`}`);
        }
      }
    } catch (error) {
      if (action === "pay" && review && error instanceof WalletDeclined) {
        attempts.delete(review.hash);
        if (pendingKey) uncertain.delete(pendingKey);
      }
      if (active()) setMessage(error instanceof WalletDeclined || error instanceof AddressError ? error.message
        : action === "resolve" ? "Couldn’t reach or verify this Lightning provider. Check the address or paste an invoice instead."
        : action === "pay"
        ? "Payment status unknown. Check your wallet before retrying. Canopy won’t resend automatically."
        : action === "receive" ? "Couldn’t verify a matching invoice. Check your wallet and make_invoice permission."
        : "Couldn’t read balance. Check your wallet and get_balance permission.");
    } finally { lock.current = false; setBusy(false); }
  }

  function preview() {
    try {
      const parsed = reviewInvoice(text);
      if (attempts.has(parsed.hash)) { setMessage(duplicate); return; }
      setReview(parsed); setMessage("");
    } catch { setMessage(invalid); }
  }

  return <>
    <div className="page-intro"><div><h1>Wallet</h1><p className="page-meta">Lightning · Nostr Wallet Connect</p></div>
      <button className="secondary-button compact" disabled={busy} onClick={onSettings}>Settings</button>
    </div>
    <section className="lightning-wallet" aria-label="Lightning wallet">
      {!connection ? <><h2>Connect a wallet</h2><p>Open Settings and save your NWC connection to send or receive sats.</p></> : <>
        <div className="wallet-connected"><span aria-hidden="true">⚡</span><div>
          <strong>{balance === undefined ? "Saved wallet" : `${balance.toLocaleString()} sats`}</strong>
          <small>{nwcConnectionSummary(connection)}</small>
        </div><button disabled={busy} onClick={() => run("balance")}>{balance === undefined ? "Balance" : "Refresh"}</button></div>
        <div className="wallet-switch">{(["Receive", "Send"] as const).map(tab =>
          <button key={tab} className={mode === tab ? "primary-button" : "secondary-button"} aria-pressed={mode === tab} disabled={busy}
            onClick={() => { setMode(tab); setReview(undefined); setMessage(""); }}>{tab}</button>)}</div>
        {mode === "Receive" ? receive ? <>
          <h2>{receive.sats.toLocaleString()} sats</h2>
          {receive.invoice.length <= 4000 && <QRCodeSVG value={receive.invoice.toUpperCase()} size={272} marginSize={4} title="Lightning invoice" />}
          <p>Expires {new Date(receive.expiresAt).toLocaleString()}. Check your wallet for settlement.</p>
          <textarea aria-label="Created invoice" readOnly value={receive.invoice} onFocus={event => event.target.select()} />
          <button className="primary-button" disabled={busy} onClick={async () => {
            try { await navigator.clipboard.writeText(receive.invoice); setMessage("Invoice copied."); }
            catch { setMessage("Select the invoice above and copy it manually."); }
          }}>Copy invoice</button>
          <button className="secondary-button" disabled={busy} onClick={() => { setReceive(undefined); setMessage(""); }}>New invoice</button>
        </> : <>
          <label>Amount in sats<input disabled={busy} value={amount} inputMode="numeric" placeholder="1000" onChange={e => setAmount(e.target.value)} /></label>
          <button disabled={busy || !amount} className="primary-button" onClick={() => run("receive")}>Create invoice</button>
        </> : review ? <>
          <h2>Pay {review.sats.toLocaleString()} sats?</h2>
          {review.address && <p>To <strong><bdi>{review.address}</bdi></strong></p>}
          {review.description && <p><bdi>{review.description}</bdi></p>}
          <p>Payment hash <code>{review.hash}</code></p>
          <p>Expires {new Date(review.expiresAt).toLocaleString()}. Wallet fees may apply. Payments are final.</p>
          <button className="primary-button" disabled={busy} onClick={() => run("pay")}>Confirm payment</button>
          <button className="secondary-button" disabled={busy} onClick={() => setReview(undefined)}>Cancel</button>
        </> : <>
          <div role="group" aria-label="Pay using" className="wallet-switch">
            {["Invoice", "Lightning address"].map((label, i) =>
              <button type="button" key={label} disabled={busy} aria-pressed={byAddress === Boolean(i)} className="secondary-button"
                onClick={() => { setByAddress(Boolean(i)); setMessage(""); }}>{label}</button>)}
          </div>
          {byAddress ? <>
            <label>Lightning address<input type="text" inputMode="email" value={address} disabled={busy} autoCapitalize="none" autoCorrect="off"
              autoComplete="off" spellCheck={false} placeholder="name@example.com" maxLength={330}
              onChange={e => { setAddress(e.target.value); setMessage(""); }} /></label>
            <label>Amount in sats<input value={addressAmount} disabled={busy} inputMode="numeric" placeholder="21"
              onChange={e => { setAddressAmount(e.target.value); setMessage(""); }} /></label>
            <p>Review requests an invoice from the provider. You’ll confirm before paying.</p>
            <button className="primary-button" disabled={busy || !address.trim() || !addressAmount} onClick={() => run("resolve")}>Review payment</button>
          </> : <>
          <label>Lightning invoice<textarea value={text} disabled={busy} placeholder="lnbc…" autoComplete="off" spellCheck={false} onChange={e => setText(e.target.value)} /></label>
          <button className="primary-button" disabled={busy || !text.trim()} onClick={preview}>Review payment</button>
          </>}
        </>}
        <div role="status">{message}</div>
      </>}
    </section>
  </>;
}
