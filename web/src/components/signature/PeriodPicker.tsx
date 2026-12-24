"use client";
import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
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
  return Number.isFinite(date.getTime()) ? new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16) : "";
}

/** Preset or custom period as ISO instants. */
export function periodFor(key: string): Period {
  const end = new Date();
  const start = new Date(end);
  if (key === "today") start.setHours(0, 0, 0, 0);
  else start.setTime(end.getTime() - (key === "7d" ? 7 : key === "30d" ? 30 : 1) * 86400000);
  return { key, from: start.toISOString(), to: end.toISOString() };
}

function rangeText(value: { from: string; to: string }, options: Intl.DateTimeFormatOptions) {
  const from = new Date(value.from), to = new Date(value.to);
  if (!Number.isFinite(from.getTime()) || !Number.isFinite(to.getTime()) || from > to) return "Custom";
  return new Intl.DateTimeFormat(undefined, options).formatRange(from, to);
}

/**
 * "Custom" segment that opens a small From/To popover beside itself. Once a range is applied the segment names it, so
 * the choice stays visible without the inputs. Nothing changes until Apply.
 */
export function CustomRange({ value, active, onApply, maxDays = 31, className = "" }: { value: { from: string; to: string }; active: boolean; onApply: (range: { from: string; to: string }) => void; maxDays?: number; className?: string }) {
  const [open, setOpen] = useState(false), [from, setFrom] = useState(""), [to, setTo] = useState("");
  const trigger = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), id = useId();
  const start = new Date(from), end = new Date(to);
  const invalid = !Number.isFinite(start.getTime()) || !Number.isFinite(end.getTime()) ? "Choose both dates." : start >= end ? "The start must be before the end." : end.getTime() - start.getTime() > maxDays * 86400000 ? `Choose at most ${maxDays} days.` : "";

  function close() { setOpen(false); trigger.current?.focus(); }
  function toggle() {
    if (open) { close(); return; }
    setFrom(localInput(new Date(value.from)));
    setTo(localInput(new Date(value.to)));
    setOpen(true);
  }

  // The top layer keeps the popover clear of cards and drawers that clip or scroll their content.
  useLayoutEffect(() => {
    const popup = panel.current;
    if (!open || !popup) return;
    popup.showPopover();
    function place() {
      const anchor = trigger.current?.getBoundingClientRect();
      if (!anchor || !popup) return;
      const width = document.documentElement.clientWidth, height = window.visualViewport?.height ?? window.innerHeight, box = popup.getBoundingClientRect();
      const below = anchor.bottom + 6, above = anchor.top - box.height - 6;
      popup.style.left = `${Math.max(12, Math.min(anchor.left, width - box.width - 12))}px`;
      popup.style.top = `${Math.max(12, below + box.height + 12 > height && above >= 12 ? above : below)}px`;
    }
    place();
    popup.querySelector("input")?.focus({ preventScroll: true });
    window.addEventListener("resize", place);
    window.addEventListener("scroll", place, true);
    return () => { window.removeEventListener("resize", place); window.removeEventListener("scroll", place, true); };
  }, [open]);

  useEffect(() => {
    if (!open) return;
    function outside(event: Event) {
      const target = event.target as Node;
      if (!panel.current?.contains(target) && !trigger.current?.contains(target)) setOpen(false);
    }
    function escape(event: KeyboardEvent) {
      if (event.key !== "Escape") return;
      event.preventDefault();
      event.stopPropagation();
      setOpen(false);
      trigger.current?.focus();
    }
    document.addEventListener("pointerdown", outside, true);
    document.addEventListener("focusin", outside);
    document.addEventListener("keydown", escape, true);
    return () => { document.removeEventListener("pointerdown", outside, true); document.removeEventListener("focusin", outside); document.removeEventListener("keydown", escape, true); };
  }, [open]);

  const full = active ? rangeText(value, { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit" }) : "";
  return (
    <>
      <button ref={trigger} type="button" className={`${styles.trigger} ${className}`} aria-pressed={active} aria-haspopup="dialog" aria-expanded={open} aria-controls={open ? id : undefined} aria-label={active ? `Custom period: ${full}` : undefined} title={active ? full : "Choose a custom period"} onClick={toggle}>
        <FiCalendar aria-hidden="true" /><span>{active ? rangeText(value, { day: "numeric", month: "short" }) : "Custom"}</span>
      </button>
      {open && (
        <div ref={panel} id={id} className={styles.popover} popover="manual" role="dialog" aria-label="Custom period">
          <form noValidate onSubmit={(event) => { event.preventDefault(); if (invalid) return; onApply({ from: start.toISOString(), to: end.toISOString() }); close(); }}>
            <label><span>From</span><input type="datetime-local" value={from} max={to || undefined} aria-invalid={Boolean(invalid)} aria-describedby={`${id}-hint`} onChange={(event) => setFrom(event.target.value)} /></label>
            <label><span>To</span><input type="datetime-local" value={to} min={from || undefined} aria-invalid={Boolean(invalid)} aria-describedby={`${id}-hint`} onChange={(event) => setTo(event.target.value)} /></label>
            <footer>
              <p id={`${id}-hint`} role="status" data-invalid={invalid ? "" : undefined}>{invalid || `Up to ${maxDays} days.`}</p>
              <button type="submit" className="st-button st-primary st-small" disabled={Boolean(invalid)}>Apply</button>
            </footer>
          </form>
        </div>
      )}
    </>
  );
}

/**
 * Segmented period control: presets plus a Custom range with from/to inputs and Apply, validated against a maximum
 * span. One component so every panel offers the same choices.
 */
export default function PeriodPicker({ value, onChange, maxDays = 31, label = "Period" }: { value: Period; onChange: (period: Period) => void; maxDays?: number; label?: string }) {
  const custom = value.key === "custom";
  return (
    <div className={styles.picker}>
      <div className={styles.segmented} data-custom={custom || undefined} role="group" aria-label={label}>
        {PRESETS.map((preset) => (
          <button key={preset.key} type="button" aria-pressed={value.key === preset.key} onClick={() => onChange(periodFor(preset.key))}>{preset.label}</button>
        ))}
        <CustomRange value={value} active={custom} maxDays={maxDays} onApply={(range) => onChange({ key: "custom", ...range })} />
      </div>
    </div>
  );
}
