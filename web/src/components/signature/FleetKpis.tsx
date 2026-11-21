"use client";
import { useEffect, useState } from "react";
import SummaryCards, { type SummaryCard } from "./SummaryCards";
import { useWorkspace } from "./WorkspaceContext";
import { scopedReadKey } from "@/lib/scopedReadCache";

type Mode = "vehicles" | "devices" | "sims";
type Metric = Omit<SummaryCard, "value"> & { key: string };
const metrics: Record<Mode, Metric[]> = {
  vehicles: [
    { key: "total", label: "Total vehicles", accent: "blue", icon: "truck", filter: "" },
    { key: "moving", label: "Moving", accent: "green", icon: "activity", filter: "moving" },
    { key: "idle", label: "Idle", accent: "amber", icon: "history", filter: "idle" },
    { key: "stopped", label: "Stopped", accent: "red", icon: "map-pin", filter: "stopped" },
    { key: "inactive", label: "Inactive", accent: "violet", icon: "chart", filter: "inactive" },
  ],
  devices: [
    { key: "total", label: "Total devices", accent: "blue", icon: "cpu", filter: "" },
    { key: "online", label: "Online", accent: "green", icon: "activity", filter: "online" },
    { key: "offline", label: "Offline", accent: "red", icon: "alert", filter: "offline" },
    { key: "never", label: "Never reported", accent: "violet", icon: "history", filter: "never" },
  ],
  sims: [
    { key: "total", label: "Total SIMs", accent: "blue", icon: "sim", filter: "" },
    { key: "active", label: "Active", accent: "green", icon: "activity", filter: "active" },
    { key: "inactive", label: "Inactive", accent: "violet", icon: "history", filter: "inactive" },
    { key: "expired", label: "Expired", accent: "red", icon: "alert", filter: "expired" },
    { key: "duplicates", label: "Duplicate numbers", accent: "amber", icon: "sim", filter: "duplicates" },
    { key: "carrier", label: "Invalid carriers", accent: "teal", icon: "alert", filter: "carrier" },
  ],
};
export default function FleetKpis({ mode, endpoint, active, onFilter }: { mode: Mode; endpoint?: string; active?: string; onFilter?: (status: string) => void }) {
  const { account, scope } = useWorkspace();
  const scopeKey = JSON.stringify(scope ?? null), target = endpoint ?? (mode === "sims" ? "/api/sim-inventory/summary" : `/api/devices/summary?kind=${mode === "vehicles" ? "vehicles" : "all"}`);
  const requestKey = JSON.stringify([mode, scopedReadKey(account, scope, target)]);
  const [revision, setRevision] = useState(0);
  const [result, setResult] = useState<{ key: string; counts: Record<string, number> | null; loading: boolean; error: string }>({ key: "", counts: null, loading: true, error: "" });
  useEffect(() => {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 15000);
    const ids = JSON.parse(scopeKey) as string[] | null;
    let disposed = false;
    async function load() {
      setResult({ key: requestKey, counts: null, loading: true, error: "" });
      try {
        if (ids?.length === 0) { setResult({ key: requestKey, counts: Object.fromEntries(metrics[mode].map(({ key }) => [key, 0])), loading: false, error: "" }); return; }
        const query = new URLSearchParams(); ids?.forEach((id) => query.append("organisationId", id));
        const response = await fetch(`${target}${target.includes("?") ? "&" : "?"}${query}`, { cache: "no-store", signal: controller.signal });
        if (!response.ok) throw Error("Summary counts could not be loaded.");
        const counts = await response.json() as Record<string, number>;
        if (!counts || metrics[mode].some(({ key }) => !Number.isSafeInteger(counts[key]) || counts[key] < 0)) throw Error("Summary counts could not be loaded.");
        if (!controller.signal.aborted) setResult({ key: requestKey, counts, loading: false, error: "" });
      } catch {
        if (!disposed) setResult({ key: requestKey, counts: null, loading: false, error: "Summary counts are unavailable. Retry to load them." });
      } finally { clearTimeout(timer); }
    }
    const start = setTimeout(() => { void load(); }, 0);
    return () => { disposed = true; clearTimeout(start); clearTimeout(timer); controller.abort(); };
  }, [mode, scopeKey, target, requestKey, revision]);
  const current = result.key === requestKey ? result : { counts: null, loading: true, error: "" };
  const cards = metrics[mode].map((metric) => ({ ...metric, value: current.counts?.[metric.key] ?? null }));
  return <SummaryCards cards={cards} loading={current.loading} error={current.error} active={active} onFilter={onFilter} onRetry={() => setRevision((value) => value + 1)} />;
}
