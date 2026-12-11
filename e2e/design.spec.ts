import { expect, test, type Page } from "@playwright/test";
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import { installDesignFixture, signIn } from "./fixtures/design-seed";

/*
 * Layout, typography and keyboard checks across phone, tablet and desktop widths.
 * Set CANOPY_SHOT_DIR to an ignored directory to also save a screenshot of each screen for visual review.
 */

const VIEWPORTS = [
  { name: "mobile-320", width: 320, height: 720 },
  { name: "mobile-390", width: 390, height: 844 },
  { name: "tablet-820", width: 820, height: 1180 },
  { name: "desktop-1440", width: 1440, height: 900 },
];

const shotDir = process.env.CANOPY_SHOT_DIR;

async function shot(page: Page, name: string) {
  if (!shotDir) return;
  mkdirSync(shotDir, { recursive: true });
  await page.waitForLoadState("networkidle").catch(() => undefined);
  await page.evaluate(() => Promise.all([...document.images].filter((image) => !image.complete && image.getBoundingClientRect().top < innerHeight).map((image) => new Promise((resolve) => { image.onload = image.onerror = resolve; setTimeout(resolve, 1500); }))));
  await page.screenshot({ path: join(shotDir, `${name}.png`) });
}

/** Visible interactive controls whose boxes overlap one another (ignoring nested controls). */
async function overlappingControls(page: Page) {
  return page.evaluate(() => {
    const selector = "button, a[href], input:not([type=hidden]), select, textarea, [role=menuitem], [role=tab], [contenteditable=true]";
    const topLayer = document.querySelector(".modal-backdrop, .media-viewer, .reaction-popover, [role=menu]");
    const scope: ParentNode = topLayer ?? document;
    // The part of an element not clipped away by scrolling/overflow ancestors.
    const visibleRect = (element: HTMLElement) => {
      let { left, top, right, bottom } = element.getBoundingClientRect();
      for (let node = element.parentElement; node; node = node.parentElement) {
        const style = getComputedStyle(node);
        if (style.overflowX === "visible" && style.overflowY === "visible") continue;
        const clip = node.getBoundingClientRect();
        left = Math.max(left, clip.left); top = Math.max(top, clip.top); right = Math.min(right, clip.right); bottom = Math.min(bottom, clip.bottom);
      }
      return { left, top, right, bottom, width: Math.max(0, right - left), height: Math.max(0, bottom - top) };
    };
    const items = [...scope.querySelectorAll<HTMLElement>(selector)].filter((element) => {
      const style = getComputedStyle(element);
      if (style.visibility === "hidden" || style.display === "none" || Number(style.opacity) === 0) return false;
      if (element.closest("[aria-hidden=true], .sr-only")) return false;
      const rect = visibleRect(element);
      if (rect.width < 1 || rect.height < 1 || rect.bottom <= 0 || rect.top >= innerHeight) return false;
      // Count only the part the user can see: the top-most element at its centre must be the control or inside it.
      const x = Math.min(innerWidth - 1, Math.max(0, rect.left + rect.width / 2));
      const y = Math.min(innerHeight - 1, Math.max(0, rect.top + rect.height / 2));
      const hit = document.elementFromPoint(x, y);
      return Boolean(hit && (element === hit || element.contains(hit) || hit.contains(element)));
    });
    // Content legitimately scrolls beneath fixed/sticky chrome, so compare controls only within the same layer.
    const layerOf = (element: HTMLElement) => {
      for (let node: HTMLElement | null = element; node; node = node.parentElement) {
        const position = getComputedStyle(node).position;
        if (position === "fixed" || position === "sticky") return node;
      }
      return null;
    };
    const describe = (element: HTMLElement) => `${element.tagName.toLowerCase()}[${element.getAttribute("aria-label") ?? element.textContent?.trim().slice(0, 30) ?? ""}]`;
    const problems: string[] = [];
    for (let i = 0; i < items.length; i += 1) {
      for (let j = i + 1; j < items.length; j += 1) {
        const a = items[i]!, b = items[j]!;
        if (a.contains(b) || b.contains(a) || layerOf(a) !== layerOf(b)) continue;
        const ra = visibleRect(a), rb = visibleRect(b);
        const w = Math.min(ra.right, rb.right) - Math.max(ra.left, rb.left);
        const h = Math.min(ra.bottom, rb.bottom) - Math.max(ra.top, rb.top);
        if (w > 2 && h > 2) problems.push(`${describe(a)} overlaps ${describe(b)} (${Math.round(w)}×${Math.round(h)})`);
      }
    }
    return problems;
  });
}

async function horizontalOverflow(page: Page) {
  return page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
}

async function expectClean(page: Page, label: string) {
  expect(await horizontalOverflow(page), `${label}: no sideways scrolling`).toBeLessThanOrEqual(0);
  expect(await overlappingControls(page), `${label}: interactive controls must not overlap`).toEqual([]);
}

for (const viewport of VIEWPORTS) {
  test(`layout is clean at ${viewport.name}`, async ({ page }) => {
    test.setTimeout(90_000);
    await page.setViewportSize({ width: viewport.width, height: viewport.height });
    const fixture = await installDesignFixture(page);
    await page.goto("/");
    await expect(page.getByRole("button", { name: "Continue with Nostr" })).toBeVisible();
    await shot(page, `${viewport.name}-01-welcome`);
    await expectClean(page, "welcome");

    await signIn(page);
    await expect(page.getByTestId("event-card")).toHaveCount(5);
    await shot(page, `${viewport.name}-02-feed`);
    await expectClean(page, "feed");

    const card = page.getByTestId("event-card").filter({ hasText: "Morning from the canopy" });
    await card.scrollIntoViewIfNeeded();
    await card.getByRole("button", { name: "Choose a reaction" }).click();
    const picker = page.getByRole("dialog", { name: "Choose a reaction" });
    await expect(picker).toBeVisible();
    await shot(page, `${viewport.name}-03-reaction-picker`);
    await expectClean(page, "reaction picker");
    await page.keyboard.press("Escape");
    await expect(picker).toHaveCount(0);

    await card.getByRole("button", { name: "More note options" }).click();
    await expect(page.getByRole("menu", { name: "Post options" })).toBeVisible();
    await shot(page, `${viewport.name}-04-note-menu`);
    await expectClean(page, "note menu");
    await page.keyboard.press("Escape");

    await page.getByRole("button", { name: "Create post" }).first().click();
    await expect(page.getByRole("dialog", { name: "Create a post" })).toBeVisible();
    await shot(page, `${viewport.name}-05-composer`);
    await expectClean(page, "composer");
    await page.keyboard.press("Escape");

    await page.getByRole("button", { name: /Open account options/ }).click();
    await shot(page, `${viewport.name}-06-account`);
    await expectClean(page, "account menu");
    await page.getByRole("button", { name: "Settings", exact: true }).click();
    await expect(page.getByRole("dialog", { name: "Settings" })).toBeVisible();
    await shot(page, `${viewport.name}-07-settings`);
    await expectClean(page, "settings");
    await page.keyboard.press("Escape");

    await page.getByRole("button", { name: /View Andy With A Rather Long Display Name's profile/ }).first().click();
    await expect(page.getByRole("heading", { name: "Andy With A Rather Long Display Name" }).first()).toBeVisible();
    await shot(page, `${viewport.name}-08-profile`);
    await expectClean(page, "profile");

    await page.getByRole("button", { name: "Search", exact: true }).click();
    await shot(page, `${viewport.name}-09-search`);
    await expectClean(page, "search");

    await page.getByRole("button", { name: /^Activity/ }).click();
    await shot(page, `${viewport.name}-10-activity`);
    await expectClean(page, "activity");

    await page.goto(`/feed`);
    await page.getByTestId("event-card").first().waitFor();
    expect(fixture.signed.filter((event) => event.kind !== 27235)).toEqual([]);
    expect(fixture.blockedNetwork).toEqual([]);
  });
}

/** Controls whose visible centre is covered by something else (for example the fixed navigation). */
async function coveredCentres(page: Page, selector: string) {
  return page.evaluate((query) => [...document.querySelectorAll<HTMLElement>(query)].flatMap((element) => {
    const rect = element.getBoundingClientRect();
    if (rect.width < 1 || rect.bottom <= 0 || rect.top >= innerHeight) return [];
    const hit = document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2);
    return hit && (hit === element || element.contains(hit)) ? [] : [`${element.getAttribute("aria-label") ?? element.textContent?.trim().slice(0, 24)} covered by ${hit?.className || hit?.tagName}`];
  }), selector);
}

/** Visible text smaller than the kit's 12px floor, and button text clipped by its own box. */
async function textProblems(page: Page) {
  return page.evaluate(() => {
    const problems: string[] = [];
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      const parent = node.parentElement;
      if (!parent || !node.textContent?.trim() || parent.closest(".sr-only, .action-label, [hidden]")) continue;
      const rect = parent.getBoundingClientRect();
      const style = getComputedStyle(parent);
      if (rect.width < 2 || rect.height < 2 || style.visibility === "hidden" || style.clip === "rect(0px, 0px, 0px, 0px)" || rect.bottom <= 0 || rect.top >= innerHeight) continue;
      if (parseFloat(style.fontSize) < 11.95) problems.push(`"${node.textContent.trim().slice(0, 30)}" is ${style.fontSize}`);
    }
    for (const button of document.querySelectorAll<HTMLElement>("button")) {
      const rect = button.getBoundingClientRect();
      if (rect.width < 2 || rect.bottom <= 0 || rect.top >= innerHeight || getComputedStyle(button).whiteSpace === "normal") continue;
      if (button.scrollWidth > button.clientWidth + 1) problems.push(`button "${button.textContent?.trim().slice(0, 30)}" text is clipped`);
    }
    return problems;
  });
}

test("keyboard focus never disappears behind the phone navigation", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 700 });
  await installDesignFixture(page);
  await signIn(page);
  for (let index = 0; index < 70; index += 1) {
    await page.keyboard.press("Tab");
    const problem = await page.evaluate(() => {
      const element = document.activeElement as HTMLElement | null;
      if (!element || element === document.body || element.closest(".bottom-nav, .topbar")) return undefined;
      const rect = element.getBoundingClientRect();
      const hit = document.elementFromPoint(rect.left + rect.width / 2, Math.min(innerHeight - 1, rect.top + rect.height / 2));
      return hit && (hit === element || element.contains(hit)) ? undefined : `${element.getAttribute("aria-label") ?? element.textContent?.trim().slice(0, 30)} is hidden behind ${hit?.closest("nav, header")?.className ?? hit?.className}`;
    });
    expect(problem).toBeUndefined();
  }
});

test("reaction picker controls are reachable at 320px with the largest text", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.addInitScript(() => localStorage.setItem("canopy.display.v1", JSON.stringify({ size: "largest", spacing: "relaxed", typeface: "geist" })));
  await installDesignFixture(page);
  await signIn(page);
  const card = page.getByTestId("event-card").filter({ hasText: "Morning from the canopy" });
  await card.getByRole("button", { name: "Choose a reaction" }).click();
  const picker = page.getByRole("dialog", { name: "Choose a reaction" });
  for (const control of [picker.getByRole("button", { name: "React with 🤙" }), picker.getByRole("button", { name: "React with a dislike" }), picker.getByRole("button", { name: "React with grinning" }), picker.getByRole("button", { name: "React with custom emoji :canopy:" }), picker.getByRole("textbox", { name: "Any emoji" })]) {
    await control.scrollIntoViewIfNeeded();
    const box = await control.boundingBox();
    expect(box!.height).toBeGreaterThanOrEqual(43.5);
    expect(await control.evaluate((element) => {
      const rect = element.getBoundingClientRect();
      const hit = document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2);
      return Boolean(hit && (hit === element || element.contains(hit)));
    })).toBe(true);
  }
  expect(await coveredCentres(page, ".reaction-popover .reaction-freeform button")).toEqual([]);
  await shot(page, "type-largest-320-picker-reachable");
});

for (const size of ["smallest", "largest"] as const) {
  test.describe(`touch screen at the ${size} text size`, () => {
    test.use({ hasTouch: true, isMobile: true });
    test(`controls keep 44px targets and readable text (${size})`, async ({ page }) => {
      await page.setViewportSize({ width: 390, height: 844 });
      await page.addInitScript((value) => localStorage.setItem("canopy.display.v1", JSON.stringify({ size: value, spacing: "default", typeface: "geist" })), size);
      const fixture = await installDesignFixture(page);
      await signIn(page);
      const small = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>("button, [role=menuitem], .upload-button, .segmented label")].flatMap((element) => {
        if (element.closest(".profile-reference, .sr-only")) return [];
        const rect = element.getBoundingClientRect();
        if (rect.width < 1 || rect.bottom <= 0 || rect.top >= innerHeight) return [];
        return rect.height < 43.5 || rect.width < 43.5 ? [`${element.getAttribute("aria-label") ?? element.textContent?.trim().slice(0, 24)} ${Math.round(rect.width)}×${Math.round(rect.height)}`] : [];
      }));
      expect(small).toEqual([]);
      expect(await textProblems(page)).toEqual([]);
      await expectClean(page, `${size} touch feed`);
      expect(fixture.blockedNetwork).toEqual([]);
    });
  });
}

test("bundled Geist loads from the app origin", async ({ page }) => {
  const fontResponses: Array<{ url: string; type: string | null }> = [];
  page.on("response", (response) => { if (response.url().endsWith(".woff2")) fontResponses.push({ url: response.url(), type: response.headers()["content-type"] ?? null }); });
  await installDesignFixture(page);
  await page.goto("/");
  const loaded = await page.evaluate(async () => { await document.fonts.ready; return [...document.fonts].filter((face) => face.status === "loaded").map((face) => face.family.replaceAll("\"", "")); });
  expect(loaded).toContain("Geist");
  expect(fontResponses.length).toBeGreaterThan(0);
  for (const response of fontResponses) {
    expect(new URL(response.url).origin).toBe(new URL(page.url()).origin);
    expect(response.type).toBe("font/woff2");
  }
});

test("typography controls persist and keep layouts clean at both extremes", async ({ page }) => {
  test.setTimeout(90_000);
  await page.setViewportSize({ width: 320, height: 720 });
  await installDesignFixture(page);
  await signIn(page);
  await page.getByRole("button", { name: /Open account options/ }).click();
  await page.getByRole("button", { name: "Text and display" }).click();
  const dialog = page.getByRole("dialog", { name: "Text and display" });
  await expect(dialog.getByRole("radio", { name: "Dark" })).toBeChecked();
  await dialog.getByRole("radio", { name: "Light" }).check();
  await expect(page.locator("html")).toHaveCSS("color-scheme", "light");
  await dialog.getByRole("radio", { name: "Largest" }).check();
  await dialog.getByRole("radio", { name: "Relaxed" }).check();
  await expect.poll(() => page.evaluate(() => getComputedStyle(document.documentElement).fontSize)).toBe("20px");
  await shot(page, "type-largest-settings");
  await page.keyboard.press("Escape");
  await page.reload();
  await page.getByTestId("event-card").first().waitFor();
  await expect.poll(() => page.evaluate(() => getComputedStyle(document.documentElement).fontSize)).toBe("20px");
  await expect(page.locator("html")).toHaveCSS("color-scheme", "light");
  await shot(page, "type-largest-320-feed");
  await expectClean(page, "largest feed at 320");
  await page.getByTestId("event-card").first().getByRole("button", { name: "Choose a reaction" }).click();
  await shot(page, "type-largest-320-picker");
  await expectClean(page, "largest picker at 320");
  await page.keyboard.press("Escape");

  await page.getByRole("button", { name: /Open account options/ }).click();
  await page.getByRole("button", { name: "Text and display" }).click();
  await page.getByRole("dialog", { name: "Text and display" }).getByRole("radio", { name: "Dark" }).check();
  await expect(page.locator("html")).toHaveCSS("color-scheme", "dark");
  await page.getByRole("dialog", { name: "Text and display" }).getByRole("radio", { name: "Smallest" }).check();
  await page.getByRole("dialog", { name: "Text and display" }).getByRole("radio", { name: "Compact" }).check();
  await expect.poll(() => page.evaluate(() => getComputedStyle(document.documentElement).fontSize)).toBe("14px");
  await page.keyboard.press("Escape");
  await page.setViewportSize({ width: 1440, height: 900 });
  await shot(page, "type-smallest-1440-feed");
  await expectClean(page, "smallest feed at 1440");
});

test("primary navigation and note actions are reachable by keyboard with visible focus", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 860 });
  await installDesignFixture(page);
  await signIn(page);
  const reached = new Set<string>();
  for (let index = 0; index < 60; index += 1) {
    await page.keyboard.press("Tab");
    const info = await page.evaluate(() => {
      const element = document.activeElement as HTMLElement | null;
      if (!element || element === document.body) return undefined;
      const style = getComputedStyle(element);
      return { label: element.getAttribute("aria-label") || element.textContent?.trim() || "", focusVisible: style.outlineStyle !== "none" || style.boxShadow !== "none" };
    });
    if (!info) continue;
    expect(info.focusVisible, `focus ring on ${info.label}`).toBe(true);
    reached.add(info.label);
  }
  for (const label of ["Search", "Create post", "Choose a reaction", "Reply to note"]) {
    expect([...reached].some((value) => value.startsWith(label)), `reached ${label}`).toBe(true);
  }
});
