"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { rowsFrom, type DataRow } from "./data";

type State = { key: string; rows: DataRow[]; total: number; nextPage: number; hasMore: boolean; loading: boolean; loadingMore: boolean; error: string };
const empty = (key: string): State => ({ key, rows: [], total: 0, nextPage: 0, hasMore: false, loading: true, loadingMore: false, error: "" });
export function useMileageData(dates: { from: string; to: string } | null, scope: string[] | null, search: string) {
  const key = JSON.stringify([dates?.from ?? "", dates?.to ?? "", scope === null ? null : [...scope].sort(), search.trim()]);
  const [result, setResult] = useState<State>(() => empty(""));
  const active = useRef<AbortController | null>(null), pending = useRef(false);
  const load = useCallback(async (page: number, append: boolean, signal: AbortSignal) => {
    if (signal.aborted || pending.current) return;
    pending.current = true;
    const [from, to, selected, query] = JSON.parse(key) as [string, string, string[] | null, string];
    let invalid = "";
    if (from && to && (!Number.isFinite(Date.parse(from)) || !Number.isFinite(Date.parse(to)) || Date.parse(from) >= Date.parse(to) || Date.parse(to) - Date.parse(from) > 31 * 86400000)) invalid = "Choose a valid period of at most 31 days.";
    if (!from || !to || selected?.length === 0 || invalid) {
      setResult({ ...empty(key), loading: false, error: invalid }); pending.current = false; return;
    }
    setResult((previous) => ({ ...(append && previous.key === key ? previous : empty(key)), loading: !append, loadingMore: append, error: "" }));
    const params = new URLSearchParams({ from, to, page: String(page), size: "50", search: query });
    selected?.forEach((id) => params.append("organisationId", id));
    try {
      const response = await fetch(`/api/dashboard/mileage?${params}`, { cache: "no-store", signal });
      if (await redirectIfUnauthorized(response)) return;
      if (!response.ok) throw Error("Mileage is temporarily unavailable.");
      const value = await response.json();
      if (!signal.aborted) setResult((previous) => ({ key, rows: [...(append && previous.key === key ? previous.rows : []), ...rowsFrom(value)], total: Number(value.totalElements ?? 0), nextPage: page + 1, hasMore: value.last === false, loading: false, loadingMore: false, error: "" }));
    } catch (cause) {
      if (!signal.aborted) setResult((previous) => ({ ...(append && previous.key === key ? previous : empty(key)), loading: false, loadingMore: false, error: cause instanceof Error ? cause.message : "Mileage unavailable." }));
    } finally { if (active.current?.signal === signal) pending.current = false; }
  }, [key]);
  useEffect(() => {
    const controller = new AbortController(); active.current = controller; pending.current = false;
    const timer = setTimeout(() => void load(0, false, controller.signal), 200);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [load]);
  const current = result.key === key ? result : empty(key);
  return { ...current, loadMore: () => { if (current.hasMore && !current.loading && !current.loadingMore && active.current) void load(current.nextPage, true, active.current.signal); } };
}
