import { readSnapshot, saveSnapshot, type Snapshot } from "../lib/wallet-cache";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { QRCodeSVG } from "qrcode.react";
import { addressWithNwc, balanceWithNwc, historyWithNwc, loadNwcConnection, makeInvoiceWithNwc, payInvoiceWithNwc, WalletDeclined } from "../lib/nwc";
import { WalletIcon, WalletScanner } from "./WalletScanner";
import { AddressError, parseLightningAddress, resolveAddress } from "../lib/lightning-address";
import { checkPaymentProof, reviewInvoice } from "../lib/wallet-invoice";

type Invoice = ReturnType<typeof reviewInvoice> & { address?: string };
type Props = {
  connection?: string;
  suspended?: boolean;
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

type Screen = "Wallet" | "Receive" | "Send" | "History";


export function WalletPage({ connection, onSettings, pubkey, pool, suspended }: Props) {
  const [mode, setMode] = useState<Screen>("Wallet");
  const [scanning, setScanning] = useState(false);
  const [settingAmount, setSettingAmount] = useState(false);
  const [note, setNote] = useState("");
  const [lud16, setLud16] = useState<string>();
  const [history, setHistory] = useState<Snapshot<"history">>();
  const [readStatus, setReadStatus] = useState("");
  const [reload, setReload] = useState(0);
  const [byAddress, setByAddress] = useState(false);
  const [address, setAddress] = useState("");
  const [addressAmount, setAddressAmount] = useState("");
  const [amount, setAmount] = useState("");
  const [text, setText] = useState("");
  const [receive, setReceive] = useState<Invoice>();
  const [review, setReview] = useState<Invoice>();
  const [balance, setBalance] = useState<Snapshot<"balance">>();
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const generation = useRef(0);
  const panel = useRef<HTMLElement>(null);

  useLayoutEffect(() => {
    generation.current++;
    lock.current = false;
    setBusy(false); setMode("Wallet"); setReceive(undefined); setReview(undefined);
    setLud16(undefined); setHistory(undefined); setBalance(undefined);
    setNote(""); setAmount(""); setText(""); setAddress(""); setAddressAmount(""); setMessage("");
    return () => { generation.current++; };
  }, [connection, pubkey]);

  useEffect(() => {
    let active = true;
    setReadStatus("");
    if (!connection) return;
    if (loadNwcConnection(pubkey) !== connection) {
      setReadStatus("Wallet changed. Reload Canopy to continue."); return;
    }
    const current = () => active && loadNwcConnection(pubkey) === connection;
    if (mode === "Wallet" || mode === "History") {
      setReadStatus("Refreshing…");
      if (mode === "Wallet") void readSnapshot(pubkey, connection, "balance").then(saved => {
        if (saved && current()) setBalance(existing => existing ?? saved);
      });
      else void readSnapshot(pubkey, connection, "history").then(saved => {
        if (saved && current()) setHistory(existing => existing ?? saved);
      });
    }
    // Background reads never lock Send or Receive. Ignore stale replies after navigating.
    const task = window.setTimeout(async () => {
      try {
        if (mode === "Wallet") {
          const sats = await balanceWithNwc(connection, pool);
          if (current()) {
            const saved = { at: Date.now(), value: sats };
            setBalance(saved);
            setReadStatus("");
            void saveSnapshot(pubkey, connection, "balance", saved, () => loadNwcConnection(pubkey) === connection);
          }
        } else if (mode === "Receive") {
          setReadStatus("Checking for a Lightning address…");
          const address = await addressWithNwc(connection, pool);
          if (active) { setLud16(address); setReadStatus(address ? "" : "No Lightning address registered."); }
        } else if (mode === "History") {
          const rows = await historyWithNwc(connection, pool);
          if (current()) {
            const saved = { at: Date.now(), value: rows };
            setHistory(saved);
            setReadStatus("");
            void saveSnapshot(pubkey, connection, "history", saved, () => loadNwcConnection(pubkey) === connection);
          }
        }
      } catch {
        if (!active) return;
        setReadStatus(mode === "Wallet" ? "Couldn’t refresh balance. Check get_balance permission."
          : mode === "History" ? "Couldn’t refresh history. Check list_transactions permission."
          : "Address unavailable. Check get_info permission or create an invoice.");
      }
    }, 0);
    return () => { active = false; window.clearTimeout(task); };
  }, [connection, pubkey, mode, pool, reload]);

  function go(screen: Screen) {
    setMode(screen); setReview(undefined); setMessage(""); setReadStatus("");
    setScanning(screen === "Send" && Boolean(navigator.mediaDevices?.getUserMedia));
    setByAddress(false); setAddress(""); setAddressAmount(""); setText("");
    setSettingAmount(false); setLud16(undefined);
    if (screen === "Receive" && receive && receive.expiresAt <= Date.now()) setReceive(undefined);
    panel.current?.scrollIntoView?.({ block: "start" });
  }

  async function run(action: "receive" | "pay" | "resolve") {
    if (!connection || lock.current) return;
    if (loadNwcConnection(pubkey) !== connection) {
      setMessage("The saved connection changed. Reload Canopy before continuing.");
      return;
    }
    const token = generation.current;
    const active = () => token === generation.current;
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
      } else if (action === "receive") {
        const sats = Number(amount);
        if (!/^[1-9]\d*$/.test(amount) || !Number.isSafeInteger(sats * 1000)) {
          setMessage("Enter a positive whole number of sats."); return;
        }
        const result = reviewInvoice(await makeInvoiceWithNwc(connection, sats, pool, note));
        if (result.sats !== sats) throw new Error("Amount mismatch");
        if (active()) { setReceive(result); setSettingAmount(false); setMessage(""); }
      } else {
        setReview(undefined);
        if (!review || review.expiresAt <= Date.now()) { setMessage(invalid); return; }
        if (attempts.has(review.hash) || (pendingKey && uncertain.has(pendingKey))) { setMessage(duplicate); return; }
        attempts.add(review.hash);
        if (pendingKey) uncertain.add(pendingKey);
        const paid = await payInvoiceWithNwc(connection, review.invoice, pool, 60_000);
        await checkPaymentProof(paid.preimage, review.hash);
        if (pendingKey) uncertain.delete(pendingKey);
        if (active()) {
          go("Wallet");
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
        : "Couldn’t verify a matching invoice. Check your wallet and make_invoice permission.");
    } finally { if (active()) { lock.current = false; setBusy(false); } }
  }

  function preview(raw: string) {
    try {
      const parsed = reviewInvoice(raw);
      if (attempts.has(parsed.hash)) { setMessage(duplicate); return; }
      setReview(parsed); setMessage("");
    } catch { setMessage(invalid); }
  }

  function manual(reason = "") {
    setScanning(false); setMessage(reason);
  }

  function readPayment(raw: string) {
    manual();
    if (raw.includes("@")) {
      try {
        const target = parseLightningAddress(raw);
        setByAddress(true); setAddress(target.address); setAddressAmount("");
      } catch { setMessage("Use a Lightning address or a fixed-amount invoice."); }
    } else {
      setByAddress(false); setText(""); preview(raw);
    }
  }

  const payment = receive?.invoice ?? lud16;
  async function share(copy: boolean) {
    if (!payment) return;
    if (receive && receive.expiresAt <= Date.now()) {
      setReceive(undefined); setSettingAmount(true); setMessage("Invoice expired. Create a new invoice."); return;
    }
    const token = generation.current;
    try {
      if (copy) await navigator.clipboard.writeText(payment);
      else await navigator.share({ text: payment });
      if (copy && token === generation.current) setMessage(receive ? "Invoice copied." : "Address copied.");
    } catch (error) {
      if (token === generation.current && !(error instanceof DOMException && error.name === "AbortError")) {
        setMessage(copy ? "Select the text and copy it manually." : "Sharing unavailable. Use Copy instead.");
      }
    }
  }

  const home = mode === "Wallet";
  const snapshot = home ? balance : history;
  const updated = snapshot && <p>Last updated {new Date(snapshot.at).toLocaleString()}</p>;
  const refresh = <button className="wallet-icon" aria-label="Refresh" onClick={() => setReload(n => n + 1)}><WalletIcon name="refresh"/></button>;

  return <section ref={panel} className="lightning-wallet" aria-label="Lightning wallet">
    <div className="wallet-heading">
      {home ? <h1><img className="brand-icon" src="/brand/voxel/canopy-icon-48.png" width="28" height="28" alt=""/>Wallet</h1> : <>
        <button className="wallet-icon" aria-label="Back to wallet" disabled={busy} onClick={() => go("Wallet")}><WalletIcon name="back"/></button>
        <h1>{mode}</h1>
      </>}
      {home ? <button className="wallet-icon" aria-label="Wallet settings" onClick={onSettings}><WalletIcon name="settings"/></button>
        : mode === "History" ? refresh : <span className="wallet-icon"/>}
    </div>
    {!connection ? <div className="wallet-center">
      <h2>Connect a wallet</h2>
      <p>Save a Nostr Wallet Connect connection to send and receive sats.</p>
      <button className="wallet-primary" onClick={onSettings}>Open settings</button>
    </div> : home ? <>
      <div className="wallet-center">
        <span className="wallet-kicker">Lightning balance</span>
        <div className="wallet-balance">{balance === undefined ? "—" : balance.value.toLocaleString()} <span>sats</span></div>
        {updated}
        {refresh}
        {readStatus && <p role="status">{readStatus}</p>}
        {message && <p role="status">{message}</p>}
      </div>
      <button className="wallet-history" onClick={() => go("History")}><WalletIcon name="up"/>History</button>
      <div className="wallet-grid">
        <button className="wallet-outline" onClick={() => go("Receive")}>Receive</button>
        <button className="wallet-primary" onClick={() => go("Send")}><WalletIcon name="camera"/>Send</button>
      </div>
    </> : mode === "History" ? <>
      {readStatus && <p role="status">{readStatus}</p>}
      {updated}
      {history && !history.value.length && <p>No recent transactions.</p>}
      {history?.value.map((item, index) => <div className="wallet-row" key={index}>
        <div><strong>{item.incoming ? "Incoming" : "Outgoing"}</strong>
          <small>{new Date(item.created * 1000).toLocaleString()}</small></div>
        <div><strong>{item.incoming ? "+" : "−"}{item.sats.toLocaleString()} sats</strong>
          <small>{item.status}{item.fee ? ` · Fee ${item.fee} sats` : ""}</small></div>
      </div>)}
    </> : mode === "Receive" ? <div className="wallet-center wallet-receive">
      {!settingAmount && payment ? <>
        <h2>{receive ? `${receive.sats.toLocaleString()} sats` : "Lightning"}</h2>
        {payment.length <= 4000 && <QRCodeSVG className="wallet-qr" value={receive ? payment.toUpperCase() : payment}
          size={300} marginSize={4} title={receive ? "Lightning invoice" : "Lightning address"}/>}
        {receive ? <>
          <textarea aria-label="Created invoice" readOnly value={payment} onFocus={event => event.target.select()}/>
          <p>Expires {new Date(receive.expiresAt).toLocaleString()}. Check History for settlement.</p>
        </> : <strong className="wallet-address">{payment}</strong>}
        <div className="wallet-inline">
          <button className="wallet-pill" onClick={() => share(true)}><WalletIcon name="copy"/>{receive ? "Copy invoice" : "Copy"}</button>
          {typeof navigator.share === "function" && <button className="wallet-pill" onClick={() => share(false)}><WalletIcon name="share"/>Share</button>}
        </div>
        <button className="wallet-pill wallet-edit" onClick={() => { setSettingAmount(true); setMessage(""); }}>
          <WalletIcon name="edit"/>{receive ? "New invoice" : "Amount / Note"}
        </button>
        {receive && lud16 && <button onClick={() => { setReceive(undefined); setMessage(""); }}>Show Lightning address</button>}
      </> : <>
        {!settingAmount && readStatus && <p role="status">{readStatus}</p>}
        <form className="wallet-form" onSubmit={e => { e.preventDefault(); void run("receive"); }}>
          <label>Amount in sats<input disabled={busy} value={amount} inputMode="numeric" placeholder="1000" onChange={e => { setSettingAmount(true); setAmount(e.target.value); }}/></label>
          <label>Note (optional)<input disabled={busy} maxLength={140} placeholder="Visible to the payer" value={note}
            onChange={e => { setSettingAmount(true); setNote(e.target.value); }}/></label>
          <button disabled={busy || !amount} className="wallet-primary">Create invoice</button>
        </form>
        {payment && <button disabled={busy} onClick={() => { setSettingAmount(false); setMessage(""); }}>Cancel</button>}
      </>}
    </div> : review ? <div className="wallet-center wallet-review">
      <h2>Pay {review.sats.toLocaleString()} sats?</h2>
      {review.address && <p>To <strong><bdi>{review.address}</bdi></strong></p>}
      {review.description && <p><bdi>{review.description}</bdi></p>}
      <p>Payment hash <code>{review.hash}</code></p>
      <p>Expires {new Date(review.expiresAt).toLocaleString()}. Wallet fees may apply. Payments are final.</p>
      <button className="wallet-primary" disabled={busy} onClick={() => run("pay")}>Confirm payment</button>
      <button disabled={busy} onClick={() => setReview(undefined)}>Cancel</button>
    </div> : <>
      <WalletScanner disabled={busy || Boolean(suspended)} scanning={scanning} onRead={readPayment}
        onManual={manual} onScan={() => { setScanning(true); setMessage(""); }}/>
      {!scanning && <div className="wallet-form">
        <div role="group" aria-label="Pay using" className="wallet-grid">
          {["Invoice", "Lightning address"].map((label, i) =>
            <button key={label} disabled={busy} aria-pressed={byAddress === Boolean(i)}
              onClick={() => { setByAddress(Boolean(i)); setMessage(""); }}>{label}</button>)}
        </div>
        {byAddress ? <>
          <label>Lightning address<input type="text" inputMode="email" value={address} disabled={busy} autoCapitalize="none" autoCorrect="off"
            autoComplete="off" spellCheck={false} placeholder="name@example.com" maxLength={330}
            onChange={e => { setAddress(e.target.value); setMessage(""); }} /></label>
          <label>Amount in sats<input value={addressAmount} disabled={busy} inputMode="numeric" placeholder="21"
            onChange={e => { setAddressAmount(e.target.value); setMessage(""); }} /></label>
          <p>Review requests an invoice from the provider. You’ll confirm before paying.</p>
          <button className="wallet-primary" disabled={busy || !address.trim() || !addressAmount} onClick={() => run("resolve")}>Review payment</button>
        </> : <>
          <label>Lightning invoice<textarea value={text} disabled={busy} placeholder="lnbc…" autoComplete="off" spellCheck={false} onChange={e => setText(e.target.value)} /></label>
          <button className="wallet-primary" disabled={busy || !text.trim()} onClick={() => preview(text)}>Review payment</button>
        </>}
      </div>}
    </>}
    {!home && message && <p role="status">{message}</p>}
  </section>;
}
