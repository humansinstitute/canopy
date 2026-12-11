// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { DEFAULT_DISPLAY, applyDisplay, loadDisplay, normalizeDisplay } from "../src/lib/display";

describe("display preferences", () => {
  it("falls back to defaults for missing, unknown or corrupt values", () => {
    expect(normalizeDisplay(undefined)).toEqual(DEFAULT_DISPLAY);
    expect(normalizeDisplay({ size: "enormous", spacing: "relaxed", typeface: 3 })).toEqual({ ...DEFAULT_DISPLAY, spacing: "relaxed" });
    expect(loadDisplay({ getItem: () => "{not json" })).toEqual(DEFAULT_DISPLAY);
    expect(loadDisplay({ getItem: () => JSON.stringify({ size: "largest", spacing: "compact", typeface: "system" }) })).toEqual({ theme: "dark", size: "largest", spacing: "compact", typeface: "system" });
  });

  it("applies size, spacing and typeface to the root element", () => {
    const root = document.createElement("html");
    applyDisplay({ theme: "light", size: "largest", spacing: "relaxed", typeface: "system" }, root);
    expect(root.dataset.theme).toBe("light");
    expect(root.style.fontSize).toBe("20px");
    expect(root.style.getPropertyValue("--leading")).toBe("1.72");
    expect(root.style.getPropertyValue("--space")).toBe("1.15");
    expect(root.style.getPropertyValue("--sans")).toContain("system-ui");
    expect(root.dataset.textSize).toBe("largest");
  });
});
