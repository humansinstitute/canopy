import { expect, test, type Page } from "@playwright/test";
import { nip19 } from "nostr-tools";
import { installDesignFixture } from "./fixtures/design-seed";

/* The home feed "Show replies" switch: visible, accessible, device-persistent and limited to the home feed. */

const cards = (page: Page) => page.getByTestId("event-card");

async function connect(page: Page) {
  await page.goto("/");
  await page.getByRole("button", { name: "Continue with Nostr" }).click();
  await expect(page.getByRole("switch", { name: "Show replies" })).toBeVisible();
}

test("hiding replies keeps root posts and quotes, persists across reload and leaves threads intact", async ({ page }) => {
  const fixture = await installDesignFixture(page, { replyCases: true });
  await connect(page);
  const toggle = page.getByRole("switch", { name: "Show replies" });
  await expect(toggle).toHaveAttribute("aria-checked", "true");
  await expect(cards(page).filter({ hasText: "Replying with a thought" })).toHaveCount(1);
  await expect(cards(page).filter({ hasText: "Legacy positional reply" })).toHaveCount(1);
  await expect(cards(page).filter({ hasText: "never loaded" })).toHaveCount(1);
  const before = await cards(page).count();

  await toggle.focus();
  await page.keyboard.press("Space");
  await expect(toggle).toHaveAttribute("aria-checked", "false");
  await expect(cards(page).filter({ hasText: "Replying with a thought" })).toHaveCount(0);
  await expect(cards(page).filter({ hasText: "Legacy positional reply" })).toHaveCount(0);
  await expect(cards(page).filter({ hasText: "never loaded" })).toHaveCount(0);
  await expect(cards(page).filter({ hasText: "Quoting this one" })).toHaveCount(1);
  await expect(cards(page).filter({ hasText: "Morning from the canopy" })).toHaveCount(1);
  await expect(cards(page).filter({ hasText: "muted account" })).toHaveCount(0);
  expect(await cards(page).count()).toBe(before - 3);

  await page.reload();
  const login = page.getByRole("button", { name: "Continue with Nostr" });
  await expect(page.getByRole("switch", { name: "Show replies" }).or(login)).toBeVisible();
  if (await login.isVisible()) await login.click();
  await expect(page.getByRole("switch", { name: "Show replies" })).toHaveAttribute("aria-checked", "false");
  await expect(cards(page).filter({ hasText: "Quoting this one" })).toHaveCount(1);
  await expect(cards(page).filter({ hasText: "Replying with a thought" })).toHaveCount(0);

  // The reply is still part of its thread.
  await page.goto(`/event/${nip19.neventEncode({ id: fixture.noteIds.long, author: fixture.authorPubkey, kind: 1 })}`);
  await expect(cards(page).filter({ hasText: "Replying with a thought" })).toHaveCount(1);

  await page.goto("/");
  await page.getByRole("switch", { name: "Show replies" }).click();
  await expect(cards(page).filter({ hasText: "Replying with a thought" })).toHaveCount(1);
  expect(fixture.blockedNetwork).toEqual([]);
  expect(fixture.signed).toEqual([]);
});

test("a readable empty state appears when every followed note is a reply", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("canopy.feed.showReplies.v1", "false"));
  const fixture = await installDesignFixture(page, { repliesOnly: true });
  await connect(page);
  await expect(page.getByRole("heading", { name: "Only replies here right now" })).toBeVisible();
  await expect(cards(page)).toHaveCount(0);
  await page.getByRole("button", { name: "Show replies", exact: true }).and(page.locator(".empty-state button")).click();
  await expect(page.getByRole("switch", { name: "Show replies" })).toHaveAttribute("aria-checked", "true");
  await expect(cards(page)).toHaveCount(3);
  expect(fixture.blockedNetwork).toEqual([]);
});
