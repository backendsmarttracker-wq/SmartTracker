"use client";
import { useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { FiCheck, FiChevronDown, FiSearch, FiX } from "react-icons/fi";
import styles from "./SearchableSelect.module.css";

export type SelectOption = { value: string; label: string };
export default function SearchableSelect({ label, value, onChange, options, placeholder = "Select…", disabled = false, required = false, loading = false, error, onSearch, footer }: {
  label: string; value: string; onChange: (value: string) => void; options: SelectOption[];
  placeholder?: string; disabled?: boolean; required?: boolean; loading?: boolean; error?: string;
  onSearch?: (query: string) => void; footer?: ReactNode;
}) {
  const id = useId(), root = useRef<HTMLDivElement>(null), trigger = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), search = useRef<HTMLInputElement>(null);
  const [open, setOpen] = useState(false), [query, setQuery] = useState(""), [active, setActive] = useState(0);
  const filtered = onSearch ? options : options.filter(option => option.label.toLowerCase().includes(query.toLowerCase()));
  const index = Math.min(active, filtered.length - 1);
  const selected = options.find(option => option.value === value);
  function close() { setOpen(false); trigger.current?.focus(); }
  function choose(option: SelectOption) { onChange(option.value); close(); }
  function show() { if (disabled) return; setQuery(""); onSearch?.(""); setActive(Math.max(0, options.findIndex(option => option.value === value))); setOpen(true); }
  useLayoutEffect(() => {
    const popup = panel.current, button = trigger.current;
    if (!open || disabled || !popup || !button) return;
    const position = () => {
      const bounds = button.getBoundingClientRect(), width = Math.min(Math.max(bounds.width, 190), window.innerWidth - 24);
      const below = window.innerHeight - bounds.bottom - 12, above = bounds.top - 12, upwards = below < 240 && above > below;
      popup.style.width = `${width}px`;
      popup.style.left = `${Math.max(12, Math.min(bounds.left, window.innerWidth - width - 12))}px`;
      popup.style.maxHeight = `${Math.max(100, Math.min(320, upwards ? above : below))}px`;
      popup.style.top = upwards ? "auto" : `${bounds.bottom + 4}px`;
      popup.style.bottom = upwards ? `${window.innerHeight - bounds.top + 4}px` : "auto";
    };
    position(); popup.showPopover(); search.current?.focus();
    window.addEventListener("resize", position); window.addEventListener("scroll", position, true);
    return () => { window.removeEventListener("resize", position); window.removeEventListener("scroll", position, true); if (popup.matches(":popover-open")) popup.hidePopover(); };
  }, [open, disabled]);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", outside, true);
    return () => document.removeEventListener("pointerdown", outside, true);
  }, [open]);
  useEffect(() => { if (open && index >= 0) panel.current?.querySelector(`[data-option-index="${index}"]`)?.scrollIntoView({ block: "nearest" }); }, [open, index]);
  return <div ref={root} className={styles.root} onKeyDown={event => {
    if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); close(); }
    if (["ArrowDown", "ArrowUp"].includes(event.key)) { event.preventDefault(); if (!open) show(); else setActive(current => (current + (event.key === "ArrowDown" ? 1 : -1) + filtered.length) % Math.max(1, filtered.length)); }
    if (event.key === "Enter" && open) { event.preventDefault(); if (filtered[index]) choose(filtered[index]); }
    if (event.key === "Tab" && open) setOpen(false);
  }}>
    <button ref={trigger} type="button" role="combobox" aria-label={label} aria-required={required || undefined} aria-expanded={open} aria-controls={`${id}-list`} aria-haspopup="listbox" disabled={disabled} className={styles.trigger} onClick={() => open ? close() : show()}><span className={!selected ? styles.placeholder : undefined}>{selected?.label ?? placeholder}</span><FiChevronDown aria-hidden="true" /></button>
    {required && <input className={styles.validation} aria-label={`${label} selection`} tabIndex={-1} required disabled={disabled} value={value} onChange={() => {}} onInvalid={event => { event.preventDefault(); show(); }} />}
    <div ref={panel} popover="manual" className={styles.panel} onKeyDown={event => { if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); close(); } }}>
      <div className={styles.search}><FiSearch aria-hidden="true" /><input ref={search} aria-label={`Search ${label.toLowerCase()}`} placeholder="Search…" value={query} onChange={event => { setQuery(event.target.value); setActive(0); onSearch?.(event.target.value); }} /></div>
      <div id={`${id}-list`} role="listbox" aria-label={label} className={styles.options} aria-activedescendant={index >= 0 ? `${id}-option-${index}` : undefined}>
        {loading ? <p role="status">Loading…</p> : error ? <p role="alert">{error}</p> : filtered.length ? filtered.map((option, optionIndex) => <button key={option.value} id={`${id}-option-${optionIndex}`} type="button" role="option" aria-selected={option.value === value} tabIndex={-1} data-option-index={optionIndex} data-active={index === optionIndex || undefined} onPointerMove={() => setActive(optionIndex)} onClick={() => choose(option)}><span>{option.label}</span>{option.value === value && <FiCheck aria-hidden="true" />}</button>) : <p>No matching options</p>}
      </div>{footer && <div className={styles.footer}>{footer}</div>}
    </div>
  </div>;
}

export function EditableSelect({ label, value, onChange, options, disabled = false, required = false, maxLength = 128 }: { label: string; value: string; onChange: (value: string) => void; options: string[]; disabled?: boolean; required?: boolean; maxLength?: number }) {
  const [other, setOther] = useState(false);
  const custom = other || Boolean(value && !options.includes(value));
  return <div className={styles.field}><span>{label}{required ? " *" : ""}</span><SearchableSelect label={label} value={custom ? "__other__" : value} required={required} disabled={disabled} placeholder={`Select ${label.toLowerCase()}…`} options={[...options.map(option => ({ value: option, label: option })), { value: "__other__", label: "Other" }]} onChange={next => { setOther(next === "__other__"); onChange(next === "__other__" ? "" : next); }} />{custom && <input aria-label={`Custom ${label.toLowerCase()}`} placeholder={`Enter ${label.toLowerCase()}…`} maxLength={maxLength} required={required} disabled={disabled} value={value} onChange={event => onChange(event.target.value)} />}</div>;
}

/**
 * Multi-choice version of the searchable list: the panel stays open while options are ticked, and the chosen items
 * show as removable chips. An empty selection means "all" (shown as the placeholder).
 */
export function MultiSearchableSelect({ label, values, onChange, options, selectedLabels = {}, placeholder = "All", disabled = false, loading = false, error, onSearch, footer, max }: {
  label: string; values: string[]; onChange: (values: string[]) => void; options: SelectOption[]; selectedLabels?: Record<string, string>;
  placeholder?: string; disabled?: boolean; loading?: boolean; error?: string; onSearch?: (query: string) => void; footer?: ReactNode; max?: number;
}) {
  const id = useId(), root = useRef<HTMLDivElement>(null), trigger = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), search = useRef<HTMLInputElement>(null);
  const [open, setOpen] = useState(false), [query, setQuery] = useState(""), [active, setActive] = useState(0);
  const filtered = onSearch ? options : options.filter(option => option.label.toLowerCase().includes(query.toLowerCase()));
  const index = Math.min(active, filtered.length - 1);
  const known = new Map(options.map(option => [option.value, option.label]));
  const nameOf = (value: string) => known.get(value) ?? selectedLabels[value] ?? "Loading…";
  const full = max !== undefined && values.length >= max;
  function close() { setOpen(false); trigger.current?.focus(); }
  function toggle(option: SelectOption) {
    if (values.includes(option.value)) onChange(values.filter(value => value !== option.value));
    else if (!full) onChange([...values, option.value]);
  }
  function show() { if (disabled) return; setQuery(""); onSearch?.(""); setActive(0); setOpen(true); }
  useLayoutEffect(() => {
    const popup = panel.current, button = trigger.current;
    if (!open || disabled || !popup || !button) return;
    const position = () => {
      const bounds = button.getBoundingClientRect(), width = Math.min(Math.max(bounds.width, 220), window.innerWidth - 24);
      const below = window.innerHeight - bounds.bottom - 12, above = bounds.top - 12, upwards = below < 240 && above > below;
      popup.style.width = `${width}px`;
      popup.style.left = `${Math.max(12, Math.min(bounds.left, window.innerWidth - width - 12))}px`;
      popup.style.maxHeight = `${Math.max(100, Math.min(320, upwards ? above : below))}px`;
      popup.style.top = upwards ? "auto" : `${bounds.bottom + 4}px`;
      popup.style.bottom = upwards ? `${window.innerHeight - bounds.top + 4}px` : "auto";
    };
    position(); popup.showPopover(); search.current?.focus();
    window.addEventListener("resize", position); window.addEventListener("scroll", position, true);
    return () => { window.removeEventListener("resize", position); window.removeEventListener("scroll", position, true); if (popup.matches(":popover-open")) popup.hidePopover(); };
  }, [open, disabled]);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", outside, true);
    return () => document.removeEventListener("pointerdown", outside, true);
  }, [open]);
  useEffect(() => { if (open && index >= 0) panel.current?.querySelector(`[data-option-index="${index}"]`)?.scrollIntoView({ block: "nearest" }); }, [open, index]);
  const summary = values.length === 0 ? placeholder : `${values.length} selected`;
  return <div ref={root} className={styles.root} onKeyDown={event => {
    if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); close(); }
    if (["ArrowDown", "ArrowUp"].includes(event.key)) { event.preventDefault(); if (!open) show(); else setActive(current => (current + (event.key === "ArrowDown" ? 1 : -1) + filtered.length) % Math.max(1, filtered.length)); }
    if (event.key === "Enter" && open) { event.preventDefault(); if (filtered[index]) toggle(filtered[index]); }
    if (event.key === "Tab" && open) setOpen(false);
  }}>
    <button ref={trigger} type="button" role="combobox" aria-label={label} aria-expanded={open} aria-controls={`${id}-list`} aria-haspopup="listbox" disabled={disabled} className={styles.trigger} onClick={() => open ? close() : show()}><span className={values.length ? undefined : styles.placeholder}>{summary}</span><FiChevronDown aria-hidden="true" /></button>
    {values.length > 0 && <ul className={styles.chips} aria-label={`Selected ${label.toLowerCase()}`}>
      {values.map(value => <li key={value}><span>{nameOf(value)}</span><button type="button" disabled={disabled} aria-label={`Remove ${nameOf(value)}`} onClick={() => onChange(values.filter(item => item !== value))}><FiX aria-hidden="true" /></button></li>)}
      {values.length > 1 && <li><button type="button" className={styles.clear} disabled={disabled} onClick={() => onChange([])}>Clear all</button></li>}
    </ul>}
    <div ref={panel} popover="manual" className={styles.panel} onKeyDown={event => { if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); close(); } }}>
      <div className={styles.search}><FiSearch aria-hidden="true" /><input ref={search} aria-label={`Search ${label.toLowerCase()}`} placeholder="Search…" value={query} onChange={event => { setQuery(event.target.value); setActive(0); onSearch?.(event.target.value); }} /></div>
      <div id={`${id}-list`} role="listbox" aria-multiselectable="true" aria-label={label} className={styles.options} aria-activedescendant={index >= 0 ? `${id}-option-${index}` : undefined}>
        {loading ? <p role="status">Loading…</p> : error ? <p role="alert">{error}</p> : filtered.length ? filtered.map((option, optionIndex) => { const chosen = values.includes(option.value); return <button key={option.value} id={`${id}-option-${optionIndex}`} type="button" role="option" aria-selected={chosen} aria-disabled={!chosen && full || undefined} tabIndex={-1} data-option-index={optionIndex} data-active={index === optionIndex || undefined} onPointerMove={() => setActive(optionIndex)} onClick={() => toggle(option)}><span>{option.label}</span>{chosen && <FiCheck aria-hidden="true" />}</button>; }) : <p>No matching options</p>}
      </div>{(footer || full) && <div className={styles.footer}>{full && <p className={styles.limit}>At most {max} can be selected.</p>}{footer}</div>}
    </div>
  </div>;
}
