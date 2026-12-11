import { useEffect, useState } from "react";

/*
 * Device-local reading preferences. Every length in the stylesheet is in rem, so the root size scales the whole
 * interface; spacing adjusts line height and the spacing scale together. Stored per browser, not per account,
 * because readable type depends on the screen and the reader rather than the Nostr identity.
 */

export const TEXT_SIZES = [
  { id: "smallest", label: "Smallest", px: 14 },
  { id: "small", label: "Small", px: 15 },
  { id: "default", label: "Default", px: 16 },
  { id: "large", label: "Large", px: 18 },
  { id: "largest", label: "Largest", px: 20 },
] as const;

export const SPACINGS = [
  { id: "compact", label: "Compact", lineHeight: 1.42, space: 0.85 },
  { id: "default", label: "Default", lineHeight: 1.55, space: 1 },
  { id: "relaxed", label: "Relaxed", lineHeight: 1.72, space: 1.15 },
] as const;

const GEIST = "\"Geist\", ui-sans-serif, system-ui, sans-serif";
const SYSTEM = "ui-sans-serif, system-ui, -apple-system, \"Segoe UI\", Roboto, sans-serif";
const SERIF = "\"Iowan Old Style\", \"Charter\", \"Source Serif Pro\", Georgia, ui-serif, serif";

/** Interface chrome stays sans; Serif changes only reading text (notes, quotes, highlights). */
export const TYPEFACES = [
  { id: "geist", label: "Geist", stack: GEIST, reading: GEIST },
  { id: "system", label: "System", stack: SYSTEM, reading: SYSTEM },
  { id: "serif", label: "Serif", stack: GEIST, reading: SERIF },
] as const;

export type TextSize = (typeof TEXT_SIZES)[number]["id"];
export type Spacing = (typeof SPACINGS)[number]["id"];
export type Typeface = (typeof TYPEFACES)[number]["id"];

export interface DisplayPreferences {
  theme: "dark" | "light";
  size: TextSize;
  spacing: Spacing;
  typeface: Typeface;
}

export const DEFAULT_DISPLAY: DisplayPreferences = { theme: "dark", size: "default", spacing: "default", typeface: "geist" };
const STORAGE_KEY = "canopy.display.v1";
const listeners = new Set<(preferences: DisplayPreferences) => void>();

export function normalizeDisplay(value: unknown): DisplayPreferences {
  const input = (value && typeof value === "object" ? value : {}) as Partial<Record<keyof DisplayPreferences, unknown>>;
  return {
    theme: input.theme === "light" ? "light" : "dark",
    size: TEXT_SIZES.some(({ id }) => id === input.size) ? input.size as TextSize : DEFAULT_DISPLAY.size,
    spacing: SPACINGS.some(({ id }) => id === input.spacing) ? input.spacing as Spacing : DEFAULT_DISPLAY.spacing,
    typeface: TYPEFACES.some(({ id }) => id === input.typeface) ? input.typeface as Typeface : DEFAULT_DISPLAY.typeface,
  };
}

export function loadDisplay(storage: Pick<Storage, "getItem"> = localStorage): DisplayPreferences {
  try { return normalizeDisplay(JSON.parse(storage.getItem(STORAGE_KEY) || "{}")); }
  catch { return { ...DEFAULT_DISPLAY }; }
}

export function applyDisplay(preferences: DisplayPreferences, root: HTMLElement = document.documentElement): void {
  const size = TEXT_SIZES.find(({ id }) => id === preferences.size) ?? TEXT_SIZES[2];
  const spacing = SPACINGS.find(({ id }) => id === preferences.spacing) ?? SPACINGS[1];
  const typeface = TYPEFACES.find(({ id }) => id === preferences.typeface) ?? TYPEFACES[0];
  root.style.fontSize = `${size.px}px`;
  root.style.setProperty("--leading", String(spacing.lineHeight));
  root.style.setProperty("--space", String(spacing.space));
  root.style.setProperty("--sans", typeface.stack);
  root.style.setProperty("--reading", typeface.reading);
  root.dataset.theme = preferences.theme;
  root.ownerDocument.querySelector('meta[name="theme-color"]')
    ?.setAttribute("content", preferences.theme === "light" ? "#f6f5fb" : "#0a0f1e");
  root.dataset.textSize = size.id;
  root.dataset.spacing = spacing.id;
}

/** Saves and applies preferences. Returns false when storage refused the write, so the UI can say it won't persist. */
export function saveDisplay(preferences: DisplayPreferences): boolean {
  const next = normalizeDisplay(preferences);
  applyDisplay(next);
  listeners.forEach((listener) => listener(next));
  try { localStorage.setItem(STORAGE_KEY, JSON.stringify(next)); return true; }
  catch { return false; }
}

export function useDisplayPreferences(): DisplayPreferences {
  const [preferences, setPreferences] = useState(loadDisplay);
  useEffect(() => {
    listeners.add(setPreferences);
    return () => { listeners.delete(setPreferences); };
  }, []);
  return preferences;
}
