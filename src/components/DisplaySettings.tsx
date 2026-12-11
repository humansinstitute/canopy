import { useState } from "react";
import { DEFAULT_DISPLAY, SPACINGS, TEXT_SIZES, TYPEFACES, saveDisplay, useDisplayPreferences, type DisplayPreferences } from "../lib/display";

const THEMES = [{ id: "dark", label: "Dark" }, { id: "light", label: "Light" }] as const;

function Choice<T extends string>({ legend, name, options, value, onChange }: {
  legend: string;
  name: string;
  options: readonly { id: T; label: string }[];
  value: T;
  onChange(value: T): void;
}) {
  return <fieldset className="choice-group">
    <legend>{legend}</legend>
    <div className="segmented">
      {options.map((option) => <label key={option.id} className={value === option.id ? "is-selected" : ""}>
        <input type="radio" name={name} value={option.id} checked={value === option.id} onChange={() => onChange(option.id)} />
        <span>{option.label}</span>
      </label>)}
    </div>
  </fieldset>;
}

export function DisplaySettings() {
  const preferences = useDisplayPreferences();
  const [message, setMessage] = useState<string>();
  function update(change: Partial<DisplayPreferences>) {
    setMessage(saveDisplay({ ...preferences, ...change }) ? undefined : "This browser blocked storage, so the change lasts only until reload.");
  }
  return <div className="display-settings">
    <p className="settings-copy">Saved in this browser for every account. Changes apply straight away. Serif changes note text only.</p>
    <Choice legend="Appearance" name="appearance" options={THEMES} value={preferences.theme} onChange={(theme) => update({ theme })} />
    <Choice legend="Text size" name="text-size" options={TEXT_SIZES} value={preferences.size} onChange={(size) => update({ size })} />
    <Choice legend="Line spacing" name="line-spacing" options={SPACINGS} value={preferences.spacing} onChange={(spacing) => update({ spacing })} />
    <Choice legend="Typeface" name="typeface" options={TYPEFACES} value={preferences.typeface} onChange={(typeface) => update({ typeface })} />
    <div className="display-preview" aria-hidden="true">
      <strong>Preview</strong>
      <p>Notes, names and controls follow this size. Long posts wrap to a comfortable width so they stay easy to read.</p>
    </div>
    <button type="button" className="secondary-button compact" onClick={() => update(DEFAULT_DISPLAY)}>Reset text and display</button>
    {message && <p className="form-message" role="alert">{message}</p>}
  </div>;
}
