"use client";
import { useEffect, useState } from "react";
import Icon from "./Icon";
import { useWorkspace } from "./WorkspaceContext";
import { rowsFrom, type DataRow } from "./data";
import type { Accent } from "./accent";

type Card = { label: string; value: number | null; accent: Accent; icon: string; hint?: string; filter?: string };
type Fleet = {
  total?: number; online?: number; offline?: number; neverReported?: number;
  motion?: { moving?: number; idle?: number; stopped?: number; inactive?: number };
};

const n = (value: unknown) => (typeof value === "number" && Number.isFinite(value) ? value : 0);

/**
 * Coloured summary cards across the full width of a management page: vehicles by motion, devices by
 * connection, SIM cards by plan status. Counts follow the selected account scope.
 */
export default function FleetKpis({ mode, endpoint, active, onFilter }: { mode: "vehicles" | "devices" | "sims"; endpoint?: string; active?: string; onFilter?: (status: string) => void }) {
  const { scope } = useWorkspace();
  const scopeKey = JSON.stringify(scope ?? null);
  const [cards, setCards] = useState<Card[] | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    const ids = JSON.parse(scopeKey) as string[] | null;
    const query = new URLSearchParams();
    ids?.forEach((id) => query.append("organisationId", id));
    async function load() {
      try {
        if (endpoint) {
          if (ids?.length === 0) { setCards([]); return; }
          const response = await fetch(`${endpoint}${endpoint.includes("?") ? "&" : "?"}${query}`, { cache: "no-store", signal: controller.signal });
          if (!response.ok) return;
          const counts = await response.json() as Record<string, number>;
          setCards(mode === "vehicles" ? [
            { label: "Total vehicles", value: n(counts.total), accent: "blue", icon: "truck", filter: "" },
            { label: "Moving", value: n(counts.moving), accent: "green", icon: "activity", filter: "moving" },
            { label: "Idle", value: n(counts.idle), accent: "amber", icon: "history", filter: "idle" },
            { label: "Stopped", value: n(counts.stopped), accent: "red", icon: "map-pin", filter: "stopped" },
            { label: "Inactive", value: n(counts.inactive), accent: "slate", icon: "chart", filter: "inactive" },
          ] : [
            { label: "Total devices", value: n(counts.total), accent: "blue", icon: "cpu", filter: "" },
            { label: "Online", value: n(counts.online), accent: "green", icon: "activity", filter: "online" },
            { label: "Offline", value: n(counts.offline), accent: "red", icon: "alert", filter: "offline" },
            { label: "Never reported", value: n(counts.never), accent: "slate", icon: "history", filter: "never" },
          ]);
          return;
        }
        if (mode === "sims") {
          const response = await fetch(`/api/operations/sims?size=1000&${query}`, { cache: "no-store", signal: controller.signal });
          if (!response.ok) return;
          const rows = rowsFrom(await response.json());
          const status = (row: DataRow) => String((row.payload as DataRow | undefined)?.status ?? "").toUpperCase();
          setCards([
            { label: "Total SIM cards", value: rows.length, accent: "blue", icon: "sim" },
            { label: "Active", value: rows.filter((row) => status(row) === "ACTIVE").length, accent: "green", icon: "activity" },
            { label: "Inactive", value: rows.filter((row) => status(row) === "INACTIVE").length, accent: "slate", icon: "history" },
            { label: "Expired", value: rows.filter((row) => status(row) === "EXPIRED").length, accent: "red", icon: "alert" },
          ]);
          return;
        }
        const response = await fetch(`/api/dashboard/snapshot?${query}`, { cache: "no-store", signal: controller.signal });
        if (!response.ok) return;
        const fleet = ((await response.json().catch(() => null)) as { fleet?: Fleet } | null)?.fleet;
        if (!fleet) return;
        if (mode === "vehicles") {
          setCards([
            { label: "Total vehicles", value: n(fleet.total), accent: "blue", icon: "truck" },
            { label: "Moving", value: n(fleet.motion?.moving), accent: "green", icon: "activity" },
            { label: "Idle", value: n(fleet.motion?.idle), accent: "amber", icon: "history" },
            { label: "Stopped", value: n(fleet.motion?.stopped), accent: "red", icon: "map-pin" },
            { label: "Inactive", value: n(fleet.motion?.inactive), accent: "slate", icon: "chart", hint: "No report for 15 minutes" },
          ]);
        } else {
          setCards([
            { label: "Total devices", value: n(fleet.total), accent: "blue", icon: "cpu" },
            { label: "Online", value: n(fleet.online), accent: "green", icon: "activity", hint: "Reported in the last 15 minutes" },
            { label: "Offline", value: n(fleet.offline), accent: "red", icon: "alert" },
            { label: "Never connected", value: n(fleet.neverReported), accent: "slate", icon: "history" },
          ]);
        }
      } catch {
        /* Summary cards are optional; the table below still works. */
      }
    }
    void load();
    return () => controller.abort();
  }, [mode, scopeKey, endpoint]);

  const shown = cards ?? (mode === "vehicles" ? 5 : 4);
  const list = Array.isArray(shown) ? shown : Array.from({ length: shown }, () => null);
  return (
    <section className="st-kpi-strip" aria-label="Summary" style={{ "--kpi-count": list.length } as React.CSSProperties}>
      {list.map((card, index) =>
        card ? (
          <div key={card.label} className="st-kpi-card" data-accent={card.accent} title={card.hint} role={onFilter ? "button" : undefined} tabIndex={onFilter ? 0 : undefined} aria-pressed={onFilter ? active === card.filter : undefined} onClick={onFilter ? () => onFilter(card.filter ?? "") : undefined} onKeyDown={onFilter ? (event) => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); onFilter(card.filter ?? ""); } } : undefined} style={onFilter ? { cursor: "pointer", outline: active && active === card.filter ? "2px solid var(--st-blue)" : undefined } : undefined}>
            <span className="st-kpi-card-icon" aria-hidden="true"><Icon name={card.icon} size={18} /></span>
            <span className="st-kpi-card-text">
              <small>{card.label}</small>
              <strong>{card.value == null ? "—" : card.value.toLocaleString()}</strong>
            </span>
          </div>
        ) : (
          <div key={index} className="st-kpi-card is-loading" aria-hidden="true" />
        ),
      )}
    </section>
  );
}
