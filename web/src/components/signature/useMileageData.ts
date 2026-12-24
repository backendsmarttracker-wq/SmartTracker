"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { rowsFrom, type DataRow } from "./data";

type State = { view: string; rows: DataRow[]; total: number; nextPage: number; hasMore: boolean; loading: boolean; loadingMore: boolean; error: string };
const empty = (view: string): State => ({ view, rows: [], total: 0, nextPage: 0, hasMore: false, loading: true, loadingMore: false, error: "" });
/** Distances move between requests, so a vehicle can appear in two blocks; the first one wins. */
function merge(rows: DataRow[], more: DataRow[]) {
  const seen = new Set(rows.map((row) => row.deviceId));
  return [...rows, ...more.filter((row) => !seen.has(row.deviceId))];
}
/**
 * Vehicle mileage in server blocks of 50, longest distance first. `view` names what is being looked at (a preset, or the
 * custom range): when only the clock moves `dates`, the loaded rows stay in place while they are refreshed. `need` is how
 * many rows the screen wants; further blocks load until it is met.
 */
export function useMileageData(dates: { from: string; to: string }, scope: string[] | null, search: string, view: string, need: number) {
  const selection = scope === null ? null : [...scope].sort();
  const key = JSON.stringify([dates.from, dates.to, selection, search.trim()]);
  const viewKey = JSON.stringify([view, selection, search.trim()]);
  const [result, setResult] = useState<State>(() => empty(""));
  const active = useRef<AbortController | null>(null), pending = useRef(false), shown = useRef({ view: "", blocks: 0 });
  const load = useCallback(async (page: number, append: boolean, signal: AbortSignal) => {
    if (signal.aborted || pending.current) return;
    pending.current = true;
    const [from, to, selected, query] = JSON.parse(key) as [string, string, string[] | null, string];
    const start = Date.parse(from), end = Date.parse(to);
    const invalid = !Number.isFinite(start) || !Number.isFinite(end) || start >= end || end - start > 31 * 86400000 ? "Choose a valid period of at most 31 days." : "";
    if (selected?.length === 0 || invalid) {
      shown.current = { view: "", blocks: 0 };
      setResult({ ...empty(viewKey), loading: false, error: invalid }); pending.current = false; return;
    }
    const blocks = shown.current.view === viewKey ? shown.current.blocks : 0;
    setResult((previous) => ({ ...(previous.view === viewKey ? previous : empty(viewKey)), loading: blocks === 0, loadingMore: append, error: "" }));
    try {
      // A refresh reloads every block already on screen, then swaps them in together.
      const last = append ? page : Math.max(0, blocks - 1);
      let rows: DataRow[] = [], total = 0, next = page, hasMore = true;
      for (; next <= last && hasMore; next++) {
        const params = new URLSearchParams({ from, to, page: String(next), size: "50", search: query });
        selected?.forEach((id) => params.append("organisationId", id));
        const response = await fetch(`/api/dashboard/mileage?${params}`, { cache: "no-store", signal });
        if (await redirectIfUnauthorized(response)) return;
        if (!response.ok) throw Error("Mileage is temporarily unavailable.");
        const value = await response.json();
        rows = merge(rows, rowsFrom(value)); total = Number(value.totalElements ?? 0); hasMore = value.last === false;
      }
      if (signal.aborted) return;
      shown.current = { view: viewKey, blocks: next };
      setResult((previous) => ({ view: viewKey, rows: append && previous.view === viewKey ? merge(previous.rows, rows) : rows, total, nextPage: next, hasMore, loading: false, loadingMore: false, error: "" }));
    } catch (cause) {
      if (!signal.aborted) setResult((previous) => ({ ...(previous.view === viewKey ? previous : empty(viewKey)), loading: false, loadingMore: false, error: cause instanceof Error ? cause.message : "Mileage unavailable." }));
    } finally { if (active.current?.signal === signal) pending.current = false; }
  }, [key, viewKey]);
  useEffect(() => {
    const controller = new AbortController(); active.current = controller; pending.current = false;
    const timer = setTimeout(() => void load(0, false, controller.signal), 200);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [load]);
  const current = result.view === viewKey ? result : empty(viewKey);
  const { hasMore, loading, loadingMore, error, nextPage } = current, short = current.rows.length < need;
  useEffect(() => {
    if (!short || !hasMore || loading || loadingMore || error) return;
    const timer = setTimeout(() => { if (active.current) void load(nextPage, true, active.current.signal); }, 0);
    return () => clearTimeout(timer);
  }, [short, hasMore, loading, loadingMore, error, nextPage, load]);
  /** Repeats whatever failed: the first block, or the next one. */
  const retry = () => { if (active.current) void load(nextPage, nextPage > 0, active.current.signal); };
  return { ...current, retry };
}
