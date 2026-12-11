import { expect, test } from "@playwright/test";
import { installDesignFixture, signIn } from "./fixtures/design-seed";

for (const mode of ["browser", "standalone"] as const) {
  test(`header avoids duplicate browser insets and preserves standalone protection (${mode})`, async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    const fixture = await installDesignFixture(page);
    await page.route("**/*.css", async (route) => {
      const response = await route.fetch();
      // Headless Chrome cannot supply nonzero safe-area env values or standalone display mode.
      // Substitute only those environment inputs; exercise the real shipped header CSS/layout.
      let css = (await response.text()).replaceAll("env(safe-area-inset-top)", "59px");
      if (mode === "standalone") css = css.replace(/\(display-mode:\s*browser\)/g, "(display-mode: standalone)");
      await route.fulfill({ response, body: css });
    });
    await signIn(page);
    const header = page.locator(".topbar");
    const metrics = await header.evaluate((element) => ({
      padding: Number.parseFloat(getComputedStyle(element).paddingTop),
      height: element.getBoundingClientRect().height,
      top: element.getBoundingClientRect().top,
    }));
    expect(metrics.top).toBe(0);
    expect(metrics.padding).toBe(mode === "browser" ? 0 : 59);
    if (mode === "browser") expect(metrics.height).toBeLessThanOrEqual(57);
    else expect(metrics.height).toBeGreaterThanOrEqual(103);
    expect(fixture.blockedNetwork).toEqual([]);
  });
}
