"use client";
import { useState } from "react";
import { FiCalendar } from "react-icons/fi";
import styles from "./PeriodPicker.module.css";

export type Period = { key: string; from: string; to: string };
const PRESETS = [
  { key: "today", label: "Today" },
  { key: "24h", label: "24 h" },
  { key: "7d", label: "7 d" },
  { key: "30d", label: "30 d" },
] as const;

function localInput(date: Date) {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

/** Preset or custom period as ISO instants. */
export function periodFor(key: string): Period {
  const end = new Date();
  const start = new Date(end);
  if (key === "today") start.setHours(0, 0, 0, 0);
  else start.setTime(end.getTime() - (key === "7d" ? 7 : key === "30d" ? 30 : 1) * 86400000);
  return { key, from: start.toISOString(), to: end.toISOString() };
}

/**
 * Segmented period control: presets plus a Custom range with from/to inputs and Apply, validated against a maximum
 * span. One component so every panel offers the same choices.
 */
export default function PeriodPicker({ value, onChange, maxDays = 31, label = "Period" }: { value: Period; onChange: (period: Period) => void; maxDays?: number; label?: string }) {
  const [custom, setCustom] = useState(value.key === "custom");
  const [from, setFrom] = useState(() => localInput(new Date(value.from)));
  const [to, setTo] = useState(() => localInput(new Date(value.to)));
  const start = new Date(from), end = new Date(to);
  const invalid = !Number.isFinite(start.getTime()) || !Number.isFinite(end.getTime()) ? "Choose both dates." : start >= end ? "The start must be before the end." : end.getTime() - start.getTime() > maxDays * 86400000 ? `Choose at most ${maxDays} days.` : "";
  return (
    <div className={styles.picker}>
      <div className={styles.segmented} role="group" aria-label={label}>
        {PRESETS.map((preset) => (
          <button key={preset.key} type="button" aria-pressed={!custom && value.key === preset.key} onClick={() => { setCustom(false); onChange(periodFor(preset.key)); }}>{preset.label}</button>
        ))}
        <button type="button" aria-pressed={custom} onClick={() => setCustom(true)}><FiCalendar aria-hidden="true" />Custom</button>
      </div>
      {custom && (
        <div className={styles.custom}>
          <label><span>From</span><input type="datetime-local" value={from} max={to} onChange={(event) => setFrom(event.target.value)} /></label>
          <label><span>To</span><input type="datetime-local" value={to} min={from} onChange={(event) => setTo(event.target.value)} /></label>
          <button type="button" className="st-button st-primary st-small" disabled={Boolean(invalid)} onClick={() => onChange({ key: "custom", from: start.toISOString(), to: end.toISOString() })}>Apply</button>
          {invalid && <p role="status">{invalid}</p>}
        </div>
      )}
    </div>
  );
}
