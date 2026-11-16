"use client";
import { useEffect, useState } from "react";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey, clearScopedReads } from "@/lib/scopedReadCache";
import { useWorkspace } from "./WorkspaceContext";
import type { DataRow } from "./data";
import { canReadFleetInsights } from "./access";

export type DashboardSnapshot = {
  generatedAt: string;
  fleet: {
    total: number; reporting: number; online: number; offline: number; neverReported: number;
    averageSpeedKph: number | null; averageVoltageV: number | null;
    motion: { moving: number; idle: number; stopped: number; inactive: number };
  };
  fuel: { vehicles: number; averagePercent: number | null; totalLitres: number | null; lowFuel: number } | null;
  drivers: { total: number; scored: number };
  cameras: number | null;
  openAlerts: number;
  recentActivity: DataRow[];
};

export function useDashboardData() {
  const { account, scope } = useWorkspace();
  const insightsAllowed = canReadFleetInsights(account);
  const scopeKey = scope === null ? "all" : [...scope].sort().join(",");
  const contextKey = scopedReadKey(account, scope, "dashboard");
  const [revision, setRevision] = useState(0);
  const [result, setResult] = useState<{ key: string; snapshot: DashboardSnapshot | null; insights: DataRow | null; insightsUnavailable: boolean; loading: boolean; errors: string[] }>({ key: "", snapshot: null, insights: null, insightsUnavailable: false, loading: true, errors: [] });
  useEffect(() => {
    const controller = new AbortController();
    let pending = false;
    async function load() {
      if (pending || controller.signal.aborted) return;
      pending = true;
      if (scopeKey === "") {
        setResult({ key: contextKey, snapshot: null, insights: null, insightsUnavailable: false, loading: false, errors: [] });
        pending = false;
        return;
      }
      setResult((previous) => ({ ...previous, key: contextKey, snapshot: previous.key === contextKey ? previous.snapshot : null, insights: previous.key === contextKey ? previous.insights : null, loading: true, errors: [] }));
      const params = new URLSearchParams();
      if (scopeKey !== "all") scopeKey.split(",").forEach((id) => params.append("organisationId", id));
      try {
        const insightsUrl = `/api/assistant/insights?limit=4&${params}`, snapshotUrl = `/api/dashboard/snapshot?${params}`;
        const insightsRequest = insightsAllowed ? scopedJsonRead<DataRow>(insightsUrl, contextKey + insightsUrl, controller.signal).catch(() => null) : Promise.resolve(null);
        const snapshot = await scopedJsonRead<DashboardSnapshot>(snapshotUrl, contextKey + snapshotUrl, controller.signal);
        if (!snapshot.fleet || !snapshot.drivers || !Array.isArray(snapshot.recentActivity)) throw Error("Dashboard returned an invalid response.");
        if (!controller.signal.aborted) setResult({ key: contextKey, snapshot, insights: null, insightsUnavailable: false, loading: false, errors: [] });
        const insights = await insightsRequest;
        if (!controller.signal.aborted) setResult((previous) => previous.key === contextKey ? { ...previous, insights, insightsUnavailable: insightsAllowed && insights === null } : previous);
      } catch (cause) {
        if (!controller.signal.aborted) setResult({ key: contextKey, snapshot: null, insights: null, insightsUnavailable: true, loading: false, errors: [cause instanceof Error ? cause.message : "Dashboard unavailable."] });
      } finally { pending = false; }
    }
    const initial = setTimeout(() => void load(), 0);
    const interval = setInterval(() => { if (!document.hidden) void load(); }, 30_000);
    const onVisible = () => { if (!document.hidden) void load(); };
    document.addEventListener("visibilitychange", onVisible);
    return () => { controller.abort(); clearTimeout(initial); clearInterval(interval); document.removeEventListener("visibilitychange", onVisible); };
  }, [scopeKey, contextKey, revision, insightsAllowed]);
  const current = result.key === contextKey ? result : { snapshot: null, insights: null, insightsUnavailable: false, loading: true, errors: [] };
  return { ...current, loadedAt: current.snapshot ? Date.parse(current.snapshot.generatedAt) : 0, refresh: () => { clearScopedReads(); setRevision((value) => value + 1); } };
}
