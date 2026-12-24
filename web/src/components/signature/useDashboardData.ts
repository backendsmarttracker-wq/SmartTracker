"use client";
import { useEffect, useState } from "react";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey, clearScopedReads } from "@/lib/scopedReadCache";
import { useWorkspace } from "./WorkspaceContext";
import { rowsFrom, type DataRow } from "./data";
import { canReadFleetInsights } from "./access";
import { videoApi, type VideoCamera } from "./videoShared";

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

/**
 * The insights endpoint has no page parameter: it returns the open insights, most severe first, cut to `limit`
 * (100 at most), with severity totals counted before the cut. One request therefore holds every page the card shows.
 */
const INSIGHT_LIMIT = 100;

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
        const insightsUrl = `/api/assistant/insights?limit=${INSIGHT_LIMIT}&${params}`, snapshotUrl = `/api/dashboard/snapshot?${params}`;
        const insightsRequest = insightsAllowed ? scopedJsonRead<DataRow>(insightsUrl, contextKey + insightsUrl, controller.signal).catch(() => null) : Promise.resolve(null);
        const snapshot = await scopedJsonRead<DashboardSnapshot>(snapshotUrl, contextKey + snapshotUrl, controller.signal);
        if (!snapshot.fleet || !snapshot.drivers || !Array.isArray(snapshot.recentActivity)) throw Error("Dashboard returned an invalid response.");
        if (!controller.signal.aborted) setResult((previous) => ({ key: contextKey, snapshot, insights: previous.key === contextKey ? previous.insights : null, insightsUnavailable: false, loading: false, errors: [] }));
        const insights = await insightsRequest;
        if (!controller.signal.aborted) setResult((previous) => previous.key === contextKey ? { ...previous, insights: insights ?? previous.insights, insightsUnavailable: insightsAllowed && !insights && !previous.insights } : previous);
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

type AlertPage = { context: string; page: number; rows: DataRow[]; total: number; error: string; loaded: boolean };
/** One page of the alert feed, newest first, with the vehicle and severity. A new `revision` refreshes the page on screen. */
export function useRecentAlerts(page: number, size: number, revision: number) {
  const { account, scope } = useWorkspace();
  const context = scopedReadKey(account, scope, "dashboard-alerts");
  const scopeKey = scope === null ? "all" : [...scope].sort().join(",");
  const [result, setResult] = useState<AlertPage | null>(null);
  useEffect(() => {
    const controller = new AbortController(), { signal } = controller;
    async function read(number: number) {
      const params = new URLSearchParams({ page: String(number), size: String(size), sort: "alertTime,desc" });
      if (scopeKey !== "all") scopeKey.split(",").forEach((id) => params.append("organisationId", id));
      const url = `/api/alert-feed/page?${params}`;
      const value = await scopedJsonRead<DataRow>(url, context + url, signal);
      return { page: number, rows: rowsFrom(value), total: Number(value.totalElements ?? 0) };
    }
    async function load() {
      if (scopeKey === "") { setResult({ context, page: 0, rows: [], total: 0, error: "", loaded: true }); return; }
      try {
        let value = await read(page);
        // The feed can shrink below the page being viewed; show its last page instead of an empty one.
        if (!value.rows.length && value.total > 0 && page > 0) value = await read(Math.min(page - 1, Math.ceil(value.total / size) - 1));
        if (!signal.aborted) setResult({ context, ...value, error: "", loaded: true });
      } catch (cause) {
        if (signal.aborted) return;
        const error = cause instanceof Error ? cause.message : "Alerts are temporarily unavailable.";
        setResult((previous) => previous?.context === context ? { ...previous, error } : { context, page: 0, rows: [], total: 0, error, loaded: false });
      }
    }
    const timer = setTimeout(() => void load(), 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [context, scopeKey, page, size, revision]);
  const current = result?.context === context ? result : null;
  return { rows: current?.rows ?? [], total: current?.total ?? 0, page: current?.page ?? 0, loaded: current?.loaded ?? false, error: current?.error ?? "" };
}

/** Cameras in the selected accounts, re-read with the dashboard and every minute while the page is visible. */
export function useVideoCameras(revision: number) {
  const { account, scope } = useWorkspace();
  const context = scopedReadKey(account, scope, "dashboard-video");
  const scopeKey = scope === null ? "all" : [...scope].sort().join(",");
  const [result, setResult] = useState<{ context: string; cameras: VideoCamera[] | null } | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      if (scopeKey === "") { setResult({ context, cameras: [] }); return; }
      const params = new URLSearchParams();
      if (scopeKey !== "all") scopeKey.split(",").forEach((id) => params.append("organisationId", id));
      try {
        const cameras = await videoApi<VideoCamera[]>(`/api/video/hub/cameras?${params}`, { signal: controller.signal });
        if (!controller.signal.aborted) setResult({ context, cameras: Array.isArray(cameras) ? cameras : null });
      } catch {
        // Unknown is shown as a dash; an old count could pass for a live one.
        if (!controller.signal.aborted) setResult({ context, cameras: null });
      }
    }
    const initial = setTimeout(() => void load(), 0);
    const interval = setInterval(() => { if (!document.hidden) void load(); }, 60_000);
    return () => { controller.abort(); clearTimeout(initial); clearInterval(interval); };
  }, [context, scopeKey, revision]);
  const current = result?.context === context ? result : null;
  return { cameras: current?.cameras ?? null, loading: !current };
}
