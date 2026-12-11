import { expect, test, type Page } from "@playwright/test";
import { installDesignFixture, signIn } from "./fixtures/design-seed";

/* NIP-25 reactions with Unicode and NIP-30 custom emoji, signed only by the isolated fixture key; nothing reaches a relay. */

async function reactionTemplates(fixture: { signed: Array<{ kind: number; content: string; tags: string[][] }> }) {
  return fixture.signed.filter((event) => event.kind === 7);
}

async function openPicker(page: Page, text: string) {
  const card = page.getByTestId("event-card").filter({ hasText: text });
  await card.getByRole("button", { name: "Choose a reaction" }).click();
  const picker = page.getByRole("dialog", { name: "Choose a reaction" });
  await expect(picker).toBeVisible();
  return { card, picker };
}

for (const viewport of [{ width: 390, height: 844 }, { width: 1280, height: 860 }]) {
  test(`emoji and custom emoji reactions publish correct NIP-25 tags at ${viewport.width}px`, async ({ page }) => {
    await page.setViewportSize(viewport);
    const fixture = await installDesignFixture(page);
    await signIn(page);

    // A searched Unicode emoji.
    let { card, picker } = await openPicker(page, "Morning from the canopy");
    // Composer symbols that are not valid emoji reactions must not become broken picker choices.
    await picker.getByRole("searchbox", { name: "Search emoji" }).fill("bitcoin");
    await expect(picker.getByRole("button", { name: "React with bitcoin", exact: true })).toHaveCount(0);
    await expect(picker.getByRole("button", { name: "React with bitcoin heart", exact: true })).toBeVisible();
    await picker.getByRole("searchbox", { name: "Search emoji" }).fill("fire");
    await picker.getByRole("button", { name: "React with fire" }).click();
    await expect(picker).toHaveCount(0);
    await expect(card.getByRole("status")).toContainText("Reaction published.");
    await expect.poll(async () => (await reactionTemplates(fixture)).length).toBe(1);
    const fire = (await reactionTemplates(fixture))[0]!;
    expect(fire.content).toBe("🔥");
    expect(fire.tags).toContainEqual(["e", fixture.noteIds.long, "wss://relay.one", fixture.authorPubkey]);
    expect(fire.tags).toContainEqual(["p", fixture.authorPubkey, "wss://relay.one"]);
    expect(fire.tags).toContainEqual(["k", "1"]);
    expect(fire.tags.filter((tag) => tag[0] === "emoji")).toEqual([]);
    // The seeded 🔥 from another account plus ours: one chip, two people, marked as including yours.
    await expect(card.getByRole("button", { name: /^2 🔥, including yours/ })).toBeVisible();
    await expect(card.getByRole("button", { name: "Choose a reaction" })).toContainText("🔥");

    // A custom emoji from the account's NIP-51 emoji list, via a referenced kind 30030 set.
    ({ card, picker } = await openPicker(page, "Short and sweet"));
    await picker.getByRole("button", { name: "React with custom emoji :canopy:" }).click();
    await expect.poll(async () => (await reactionTemplates(fixture)).length).toBe(2);
    const custom = (await reactionTemplates(fixture))[1]!;
    expect(custom.content).toBe(":canopy:");
    expect(custom.tags.filter((tag) => tag[0] === "emoji")).toEqual([["emoji", "canopy", fixture.emojiUrl, fixture.emojiSetAddress]]);
    expect(custom.tags).toContainEqual(["e", fixture.noteIds.plain, "wss://relay.one", fixture.authorPubkey]);
    await expect(card.getByRole("button", { name: /^2 custom emoji :canopy:, including yours/ })).toBeVisible();
    // NIP-30 shortcodes in note text render as images only when the note carries the emoji tag.
    await expect(card.locator(".event-content img.custom-emoji")).toHaveAttribute("alt", ":canopy:");

    // Any emoji typed into the free field, including ones outside the built-in list.
    ({ card, picker } = await openPicker(page, "Two frames from the ridge"));
    const any = picker.getByRole("textbox", { name: "Any emoji" });
    await any.fill("hello");
    await picker.getByRole("button", { name: "React", exact: true }).click();
    await expect(picker.getByRole("alert")).toContainText("Enter one emoji");
    await any.fill("🦩");
    await picker.getByRole("button", { name: "React", exact: true }).click();
    await expect.poll(async () => (await reactionTemplates(fixture)).length).toBe(3);
    expect((await reactionTemplates(fixture))[2]!.content).toBe("🦩");

    // Tapping someone else's reaction chip adds the same reaction.
    const longCard = page.getByTestId("event-card").filter({ hasText: "Morning from the canopy" });
    await longCard.getByRole("button", { name: /^1 likes/ }).click();
    await expect.poll(async () => (await reactionTemplates(fixture)).length).toBe(4);
    expect((await reactionTemplates(fixture))[3]!.content).toBe("+");
    await expect(longCard.getByRole("button", { name: "Like note" })).toHaveAttribute("aria-pressed", "true");
    await expect(longCard.getByRole("button", { name: "Like note" })).toHaveText("Liked");

    // Standard NIP-25 dislikes are available without needing someone else's dislike chip first.
    ({ picker } = await openPicker(page, "Morning from the canopy"));
    await picker.getByRole("button", { name: "React with a dislike", exact: true }).click();
    await expect.poll(async () => (await reactionTemplates(fixture)).length).toBe(5);
    expect((await reactionTemplates(fixture))[4]!.content).toBe("-");
  });
}

test("standard dislikes remain available when the picker shows recent reactions", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("canopy.recentReactions.v1", JSON.stringify(
    ["🔥", "🦩", "🤙", "👀"].map((content) => ({ kind: "unicode", content })),
  )));
  const fixture = await installDesignFixture(page);
  await signIn(page);
  const { picker } = await openPicker(page, "Morning from the canopy");
  await expect(picker.getByRole("region", { name: "Recently used" })).toBeVisible();
  await picker.getByRole("button", { name: "React with a dislike", exact: true }).click();
  await expect.poll(() => fixture.signed.filter((event) => event.kind === 7).map((event) => event.content)).toEqual(["-"]);
  expect(fixture.blockedNetwork).toEqual([]);
});

test("reaction picker works from the keyboard and returns focus", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 860 });
  const fixture = await installDesignFixture(page);
  await signIn(page);
  const card = page.getByTestId("event-card").filter({ hasText: "Morning from the canopy" });
  const trigger = card.getByRole("button", { name: "Choose a reaction" });
  await trigger.focus();
  await page.keyboard.press("Enter");
  const picker = page.getByRole("dialog", { name: "Choose a reaction" });
  await expect(picker.getByRole("searchbox", { name: "Search emoji" })).toBeFocused();
  // On wide screens all quick reactions fit on one row without sideways scrolling.
  expect(await picker.locator(".reaction-grid--quick").evaluate((row) => row.scrollWidth - row.clientWidth)).toBeLessThanOrEqual(0);
  await page.keyboard.press("Escape");
  await expect(picker).toHaveCount(0);
  await expect(trigger).toBeFocused();

  await page.keyboard.press("Enter");
  await expect(picker.getByRole("searchbox", { name: "Search emoji" })).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(picker.getByRole("button", { name: "React with 🤙" })).toBeFocused();
  await page.keyboard.press("ArrowRight");
  await expect(picker.getByRole("button", { name: "React with 🔥" })).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(picker).toHaveCount(0);
  await expect(trigger).toBeFocused();
  await expect.poll(() => fixture.signed.filter((event) => event.kind === 7).map((event) => event.content)).toEqual(["🔥"]);
});

test("activity shows received reactions as emoji, including custom and dislike", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installDesignFixture(page);
  await signIn(page);
  await page.getByRole("button", { name: /^Activity/ }).click();
  await expect(page.getByRole("button", { name: "Rick reacted :canopy: to your note" }).locator("img.custom-emoji")).toHaveAttribute("alt", ":canopy:");
  await expect(page.getByRole("button", { name: "Andy With A Rather Long Display Name reacted Dislike to your note" })).toContainText("👎");
  const avatar = await page.locator(".notification .avatar").first().boundingBox();
  expect(Math.abs(avatar!.width - avatar!.height)).toBeLessThan(1);
});

test("content warnings hide notes until revealed and muted accounts stay out of the feed", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installDesignFixture(page);
  await signIn(page);
  await expect(page.getByText("A note from a muted account")).toHaveCount(0);
  const warned = page.getByTestId("event-card").filter({ hasText: "Spoilers for the finale" });
  await expect(warned.getByText("The twist is that")).toHaveCount(0);
  await warned.getByRole("button", { name: "Show note" }).click();
  await expect(warned.getByText("The twist is that")).toBeVisible();
  await warned.getByRole("button", { name: "Hide note" }).click();
  await expect(warned.getByText("The twist is that")).toHaveCount(0);
});
