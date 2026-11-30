"use client";
import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { FiChevronDown, FiSearch, FiX } from "react-icons/fi";
import { useWorkspace } from "./WorkspaceContext";
import { textOf, vehicleName, type DataRow } from "./data";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey } from "@/lib/scopedReadCache";

type Result = { content: DataRow[]; nextCursor: string | null; hasMore: boolean };
type Rows = { key: string; items: DataRow[]; next: string | null; loading: boolean; error: string };
export function DeviceIdentity({ value, module }: { value: string; module: string }) {
  const { account, admin, scope } = useWorkspace();
  const url = `${admin ? "/api/admin" : "/api"}/directory/${module}/devices/${encodeURIComponent(value)}`;
  const key = scopedReadKey(account, scope, url);
  const [identity, setIdentity] = useState<{ key: string; name: string } | null>(null);
  useEffect(() => {
    if (!value) return;
    const controller = new AbortController();
    scopedJsonRead<DataRow>(url, key, controller.signal).then((row) => {
      if (!controller.signal.aborted) setIdentity({ key, name: scope === null || scope.includes(String(row.organisationId)) ? vehicleName(row) : "Device outside selection" });
    }).catch(() => { if (!controller.signal.aborted) setIdentity({ key, name: "Device unavailable" }); });
    return () => controller.abort();
  }, [url, key, value, scope]);
  return <>{!value ? "—" : identity?.key === key ? identity.name : "Loading device…"}</>;
}
export default function DevicePicker({ id, value, onChange, label = "Vehicle", required = false, disabled = false, kind = "all", module = "control" }: {
  id?: string; value: string; onChange: (id: string) => void; label?: string; required?: boolean; disabled?: boolean; kind?: "all" | "vehicles" | "sensors" | "cameras"; module?: string;
}) {
  const { account, admin, scope } = useWorkspace();
  const prefix = `${admin ? "/api/admin" : "/api"}/directory/${module}/devices`;
  const context = scopedReadKey(account, scope, prefix + kind), listId = useId();
  const [open, setOpen] = useState(false), [query, setQuery] = useState(""), [activeIndex, setActiveIndex] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [rows, setRows] = useState<Rows>({ key: "", items: [], next: null, loading: false, error: "" });
  const [selected, setSelected] = useState<{ key: string; row: DataRow | null; error: string }>({ key: "", row: null, error: "" });
  const input = useRef<HTMLInputElement>(null), panel = useRef<HTMLDivElement>(null), root = useRef<HTMLDivElement>(null), ongoing = useRef<AbortController | null>(null);
  const resultKey = context + query, selectedKey = context + value;
  const visible = rows.key === resultKey ? rows.items : [];
  const chosen = selected.key === selectedKey ? selected.row : null;
  const display = value ? chosen ? vehicleName(chosen) : selected.key === selectedKey && selected.error ? "Selected device unavailable" : "Loading selected device…" : "";
  useEffect(() => {
    if (!value) return;
    const controller = new AbortController();
    scopedJsonRead<DataRow>(`${prefix}/${encodeURIComponent(value)}`, selectedKey, controller.signal).then((row) => {
      if (controller.signal.aborted) return;
      if (scope !== null && !scope.includes(String(row.organisationId))) throw Error("Choose a device in the selected accounts.");
      setSelected({ key: selectedKey, row, error: "" });
    }).catch((error) => { if (!controller.signal.aborted) setSelected({ key: selectedKey, row: null, error: error.message }); });
    return () => controller.abort();
  }, [value, prefix, selectedKey, scope]);
  useEffect(() => {
    input.current?.setCustomValidity(value && !chosen ? "Choose an available device." : !value && query ? "Choose a matching device or clear the search." : "");
  }, [value, chosen, query]);
  useEffect(() => {
    if (!open) return;
    const controller = new AbortController(); ongoing.current = controller;
    const timer = setTimeout(async () => {
      setRows({ key: resultKey, items: [], next: null, loading: true, error: "" });
      if (scope?.length === 0) { setRows({ key: resultKey, items: [], next: null, loading: false, error: "" }); return; }
      const params = new URLSearchParams({ search: query, limit: "20", kind });
      scope?.forEach((id) => params.append("organisationId", id));
      try {
        const response = await scopedJsonRead<Result>(`${prefix}?${params}`, resultKey, controller.signal);
        if (!controller.signal.aborted) { setRows({ key: resultKey, items: response.content, next: response.nextCursor, loading: false, error: "" }); setActiveIndex(0); }
      } catch (error) { if (!controller.signal.aborted) setRows({ key: resultKey, items: [], next: null, loading: false, error: error instanceof Error ? error.message : "Devices unavailable." }); }
    }, query ? 200 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [open, query, resultKey, prefix, kind, scope, attempt]);
  useLayoutEffect(() => {
    if (!open || !panel.current) return;
    const popup = panel.current; popup.showPopover?.();
    function place() {
      const anchor = input.current?.getBoundingClientRect(); if (!anchor) return;
      const height = window.visualViewport?.height ?? innerHeight, below = height - anchor.bottom - 8, above = anchor.top - 8;
      const upward = below < 180 && above > below, available = Math.min(320, upward ? above : below);
      popup.style.width = `${Math.min(Math.max(anchor.width, 260), innerWidth - 16)}px`;
      popup.style.left = `${Math.max(8, Math.min(anchor.left, innerWidth - popup.offsetWidth - 8))}px`;
      popup.style.maxHeight = `${Math.max(48, available)}px`;
      popup.style.top = upward ? "auto" : `${anchor.bottom + 4}px`;
      popup.style.bottom = upward ? `${innerHeight - anchor.top + 4}px` : "auto";
    }
    place(); window.addEventListener("resize", place); window.addEventListener("scroll", place, true); window.visualViewport?.addEventListener("resize", place);
    return () => { popup.hidePopover?.(); window.removeEventListener("resize", place); window.removeEventListener("scroll", place, true); window.visualViewport?.removeEventListener("resize", place); };
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!root.current?.contains(event.target as Node) && !panel.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, [open]);
  useEffect(() => { if (open) document.getElementById(`${listId}-${activeIndex}`)?.scrollIntoView({ block: "nearest" }); }, [open, activeIndex, listId]);
  function choose(row: DataRow) { setSelected({ key: context + String(row.id), row, error: "" }); onChange(String(row.id)); input.current?.focus(); setOpen(false); setQuery(""); }
  async function more() {
    const controller = ongoing.current; if (!controller || controller.signal.aborted || rows.loading || !rows.next || rows.key !== resultKey || rows.items.length >= 200) return;
    setRows((previous) => ({ ...previous, loading: true, error: "" }));
    const params = new URLSearchParams({ search: query, limit: "20", kind, after: rows.next }); scope?.forEach((id) => params.append("organisationId", id));
    try { const response = await scopedJsonRead<Result>(`${prefix}?${params}`, resultKey + rows.next, controller.signal); if (!controller.signal.aborted) setRows((previous) => ({ ...previous, items: [...previous.items, ...response.content], next: response.nextCursor, loading: false })); }
    catch (error) { if (!controller.signal.aborted) setRows((previous) => ({ ...previous, loading: false, error: error instanceof Error ? error.message : "More devices could not be loaded." })); }
  }
  return <div className="st-device-picker" ref={root} onBlur={(event) => {
    if (!event.currentTarget.contains(event.relatedTarget as Node | null)) { setOpen(false); setQuery(""); }
  }} onKeyDown={(event) => {
    if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); input.current?.focus(); setOpen(false); setQuery(""); }
  }}>
    <FiSearch aria-hidden="true" />
    <input id={id} ref={input} className="st-input" role="combobox" aria-label={label} aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-activedescendant={open && visible[activeIndex] ? `${listId}-${activeIndex}` : undefined} required={required} disabled={disabled} autoComplete="off" spellCheck={false} maxLength={200} placeholder="Search vehicles, IMEI…" value={open ? query : display} onFocus={() => { setOpen(true); setQuery(""); }} onClick={() => { if (!open) { setOpen(true); setQuery(""); } }} onChange={(event) => { setQuery(event.target.value); if (value) onChange(""); setOpen(true); }} onKeyDown={(event) => {
      if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); setOpen(false); setQuery(""); }
      if (["ArrowDown", "ArrowUp"].includes(event.key)) { event.preventDefault(); setOpen(true); if (visible.length) setActiveIndex((current) => (current + (event.key === "ArrowDown" ? 1 : -1) + visible.length) % visible.length); }
      if (event.key === "Enter" && open) { event.preventDefault(); event.stopPropagation(); if (visible[activeIndex]) choose(visible[activeIndex]); }
    }} />
    <button type="button" className="st-device-picker-toggle" disabled={disabled} aria-label={value ? `Clear ${label}` : `Open ${label} choices`} onMouseDown={(event) => event.preventDefault()} onClick={() => { if (value) { onChange(""); setQuery(""); } else setOpen((current) => !current); input.current?.focus(); }}>{value ? <FiX /> : <FiChevronDown />}</button>
    {open && <div ref={panel} popover="manual" className="st-device-options">
      <div id={listId} role="listbox" aria-label={`${label} choices`} className="st-device-options-list">{visible.map((row, index) => <button key={String(row.id)} id={`${listId}-${index}`} type="button" tabIndex={-1} role="option" aria-selected={String(row.id) === value} data-active={index === activeIndex || undefined} onMouseDown={(event) => event.preventDefault()} onMouseEnter={() => setActiveIndex(index)} onClick={() => choose(row)}><strong>{vehicleName(row)}</strong><small>{textOf(row.imei)}</small></button>)}</div>
      {(!visible.length || rows.error) && <p role="status">{rows.error || (rows.loading || rows.key !== resultKey ? "Loading devices…" : query ? "No matching devices." : kind === "sensors" ? "No fuel inputs yet. Add one first in Fuel Hub › Setup › Sensors." : kind === "cameras" ? "No cameras registered in the selected accounts." : "No devices in the selected accounts.")}</p>}
      {rows.key === resultKey && rows.error && !visible.length && <button type="button" className="st-button st-small" onClick={() => setAttempt((current) => current + 1)}>Retry search</button>}
      {rows.key === resultKey && rows.next && (visible.length >= 200 ? <p>Type more of the name or IMEI to narrow these results.</p> : <button type="button" className="st-button st-small" disabled={rows.loading} onClick={() => void more()}>{rows.loading ? "Loading…" : "Load more results"}</button>)}
    </div>}
  </div>;
}
