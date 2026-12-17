import { expect, test } from "@playwright/test";
import { finalizeEvent, generateSecretKey, getPublicKey, nip44 } from "nostr-tools";
import { bytesToHex } from "nostr-tools/utils";
import { join } from "node:path";
import { installDesignFixture, signIn } from "./fixtures/design-seed";
import { boundInvoice } from "../tests/payment-fixture";

test("centered wallet, history, shareable QR, camera and photo review without payment", async ({ page }) => {
  const { ownerPubkey } = await installDesignFixture(page);
  const wallet = generateSecretKey();
  const service = getPublicKey(wallet);
  const uri = `nostr+walletconnect://${service}?relay=wss%3A%2F%2Fwallet.example&secret=${bytesToHex(generateSecretKey())}`;
  const requests: string[] = [];
  let offline = false;
  const invoice = boundInvoice("Dinner");
  const created_at = Math.floor(Date.now() / 1000);
  const subscriptions = new Map<string, string>();
  await page.routeWebSocket(/wss:\/\/wallet\.example/, socket => {
    socket.onMessage(raw => {
      const [command, value, filter] = JSON.parse(String(raw));
      if (command === "REQ") {
        if (filter.kinds.includes(13194)) {
          const info = finalizeEvent({ kind: 13194, created_at, tags: [["encryption","nip44_v2"]],
            content: "get_balance get_info list_transactions make_invoice pay_invoice" }, wallet);
          socket.send(JSON.stringify(["EVENT", value, info]));
        } else subscriptions.set(filter["#e"][0], value);
        socket.send(JSON.stringify(["EOSE", value]));
      }
      if (command !== "EVENT") return;
      socket.send(JSON.stringify(["OK", value.id, true, "saved"]));
      const key = nip44.v2.utils.getConversationKey(wallet, value.pubkey);
      const { method, params } = JSON.parse(nip44.v2.decrypt(value.content, key));
      requests.push(method);
      if (offline) return;
      if (method === "make_invoice") expect(params).toEqual({ amount: 21000, description: "Dinner" });
      const result = {
        get_info: { lud16: "alice@example.com" },
        list_transactions: { transactions: [{ type: "incoming", amount: 12000, created_at, state: "settled" }] },
        get_balance: { balance: 720332000 }, make_invoice: { invoice },
      }[String(method)];
      const response = finalizeEvent({ kind: 23195, created_at, tags: [["e",value.id],["p",value.pubkey]],
        content: nip44.v2.encrypt(JSON.stringify({ result_type: method, result }), key) }, wallet);
      socket.send(JSON.stringify(["EVENT", subscriptions.get(value.id), response]));
    });
  });
  await page.addInitScript(({ ownerPubkey, uri }) => {
    localStorage.setItem("canopy.nwc." + ownerPubkey, uri);
  }, { ownerPubkey, uri });
  await signIn(page);
  const click = (name: string) => page.getByRole("button", { name, exact: true }).click();
  const shot = async (name: string) => {
    if (process.env.CANOPY_SHOT_DIR) await page.screenshot({ path: join(process.env.CANOPY_SHOT_DIR, "wallet-" + name + ".png") });
  };
  await page.getByRole("button", { name: /Open account options/ }).click();
  await click("Wallet");
  await expect(page.getByText(/720,332/)).toBeVisible();
  await shot("home");
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(page.getByRole("button", { name: "Send", exact: true })).toBeInViewport({ratio: 1});
  await shot("desktop");
  await page.setViewportSize({ width: 390, height: 844 });
  await click("History");
  await expect(page.getByText("+12 sats")).toBeVisible();
  await click("Back to wallet");
  await click("Receive");
  await expect(page.getByText("alice@example.com")).toBeVisible();
  await shot("receive");
  const amountButton = page.getByRole("button", { name: "Amount / Note" });
  for (const viewport of [{ width: 390, height: 844 }, { width: 320, height: 640 }]) {
    await page.setViewportSize(viewport);
    const bottom = await amountButton.evaluate(button => button.getBoundingClientRect().bottom);
    await shot("receive-" + viewport.width);
    expect(bottom).toBeLessThanOrEqual(await page.locator(".bottom-nav").evaluate(nav => nav.getBoundingClientRect().top));
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await click("Amount / Note");
  await page.getByLabel("Amount in sats").fill("21");
  await page.getByLabel("Note (optional)").fill("Dinner");
  await click("Create invoice");
  await expect(page.getByLabel("Created invoice")).toHaveValue(invoice);
  const code = await page.locator(".wallet-qr").screenshot();
  await click("Back to wallet");
  await page.evaluate(async (png) => {
    const canvas = document.createElement("canvas");
    canvas.width = canvas.height = 600;
    const image = new Image();
    image.src = "data:image/png;base64," + png;
    await image.decode();
    const draw = () => canvas.getContext("2d")!.drawImage(image, 0, 0, 600, 600);
    navigator.mediaDevices.getUserMedia = async () => {
      const stream = canvas.captureStream(10);
      setTimeout(draw, 500);
      return stream;
    };
  }, code.toString("base64"));
  await click("Send");
  await shot("scanner");
  await expect(page.getByText("Pay 21 sats?")).toBeVisible();
  await shot("review");
  await click("Cancel");
  await page.getByLabel("QR code photo").setInputFiles({name: "qr.png", mimeType: "image/png", buffer: code});
  await expect(page.getByText("Pay 21 sats?")).toBeVisible();
  await click("Cancel");
  await click("Back to wallet");
  await page.evaluate(() => { navigator.mediaDevices.getUserMedia = async () => { throw new DOMException("Blocked", "NotAllowedError"); }; });
  await click("Send");
  await expect(page.getByRole("button", {name: "Camera"})).toBeVisible();
  const capture = page.getByLabel("Capture payment QR");
  await expect(capture).toHaveAttribute("capture", "environment");
  await capture.setInputFiles({name: "camera.png", mimeType: "image/png", buffer: code});
  await expect(page.getByText("Pay 21 sats?")).toBeVisible();
  expect(requests).not.toContain("pay_invoice");
  // Start a new page with the same local storage and a silent wallet.
  offline = true;
  await page.goto("/wallet");
  await expect(page.getByText(/720,332/)).toBeVisible();
  await expect(page.getByText("Refreshing…")).toBeVisible();
  await expect(page.getByText(/Last updated/)).toBeVisible();
  await click("History");
  await expect(page.getByText("+12 sats")).toBeVisible();
  await expect(page.getByText("Refreshing…")).toBeVisible();
  await shot("cached-history");
});
