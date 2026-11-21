"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { rowsFrom, type DataRow } from "./data";
import { useWorkspace } from "./WorkspaceContext";
import { canReadModule } from "./access";
import { fetchDirectory } from "@/lib/fetchDirectory";

type FleetData = {
  objects: DataRow[];
  devices: DataRow[];
  alerts: DataRow[];
  drivers: DataRow[];
  cameras: DataRow[];
  insights: DataRow | null;
};
type FleetKey = keyof FleetData;
const EMPTY: FleetData = { objects: [], devices: [], alerts: [], drivers: [], cameras: [], insights: null };
const TICK_MS = 30_000;
/** How long each source is trusted. Whole directories change rarely; live objects and alerts move. */
const STALE_MS: Record<FleetKey, number> = {
  objects: 30_000,
  alerts: 30_000,
  insights: 120_000,
  devices: 300_000,
  drivers: 300_000,
  cameras: 300_000,
};

export function useFleetData() {
  const { account, scope } = useWorkspace();
  const control = canReadModule(account, "control"),
    video = canReadModule(account, "video");
  const [data, setData] = useState<FleetData>(EMPTY),
    [loading, setLoading] = useState(true),
    [errors, setErrors] = useState<string[]>([]),
    [loadedAt, setLoadedAt] = useState(0);
  /** When each source last loaded, and the JSON it returned, for this scope/permission set. */
  const fetchedAt = useRef(new Map<FleetKey, number>());
  const lastJson = useRef(new Map<FleetKey, string>());
  const load = useCallback(
    async (signal?: AbortSignal, force = false) => {
      const now = Date.now();
      const endpoints = (
        [
          ["objects", "/api/live-tracking?tab=objects", control],
          ["devices", "/api/devices?size=500", control],
          ["alerts", "/api/telemetry?type=alerts&unacknowledgedOnly=false", control],
          ["drivers", "/api/drivers", control],
          ["cameras", "/api/dashcams", video],
          ["insights", "/api/assistant/insights?limit=30", control],
        ] as const
      ).filter(([key, , allowed]) => allowed && (force || now - (fetchedAt.current.get(key) ?? 0) >= STALE_MS[key]));
      if (!endpoints.length) return;
      const responses = await Promise.allSettled(
        endpoints.map(async ([key, url]) => {
          if (key === "devices" || key === "drivers") return { key, value: await fetchDirectory<DataRow>(url, signal) };
          if (key === "insights" && scope?.length === 0) return { key, value: null };
          const scopedUrl =
            key === "insights" && scope !== null
              ? url + scope.map((id) => `&organisationId=${encodeURIComponent(id)}`).join("")
              : url;
          const response = await fetch(scopedUrl, { signal, cache: "no-store" });
          if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
          if (!response.ok) throw Error(`${key[0].toUpperCase() + key.slice(1)} unavailable`);
          return { key, value: await response.json() };
        }),
      );
      if (signal?.aborted) return;
      const changed: Partial<FleetData> = {};
      const failures: string[] = [];
      responses.forEach((result) => {
        if (result.status === "fulfilled") {
          const { key, value } = result.value;
          const next = key === "insights" ? (value as DataRow | null) : rowsFrom(value);
          fetchedAt.current.set(key, Date.now());
          const json = JSON.stringify(next);
          // Unchanged sources keep their array identity so consumers do not re-render.
          if (lastJson.current.get(key) === json) return;
          lastJson.current.set(key, json);
          (changed as Record<FleetKey, unknown>)[key] = next;
        } else if (result.reason?.name !== "AbortError")
          failures.push(result.reason?.message ?? "Fleet data unavailable");
      });
      if (Object.keys(changed).length) {
        setData((current) => ({ ...current, ...changed }));
        setLoadedAt(Date.now());
      }
      setErrors((current) => (current.join("\n") === failures.join("\n") ? current : failures));
      setLoading(false);
    },
    [control, video, scope],
  );
  useEffect(() => {
    // A new scope or permission set starts from scratch.
    fetchedAt.current.clear();
    lastJson.current.clear();
    const controller = new AbortController();
    const tick = () => {
      if (document.hidden) return;
      void load(controller.signal);
    };
    const initial = setTimeout(() => void load(controller.signal, true), 0);
    const timer = setInterval(tick, TICK_MS);
    // Hidden tabs pause polling; coming back refreshes whatever went stale meanwhile.
    document.addEventListener("visibilitychange", tick);
    return () => {
      controller.abort();
      clearTimeout(initial);
      clearInterval(timer);
      document.removeEventListener("visibilitychange", tick);
    };
  }, [load]);
  const refresh = useCallback(() => void load(undefined, true), [load]);
  return { ...data, loading, errors, loadedAt, refresh };
}
