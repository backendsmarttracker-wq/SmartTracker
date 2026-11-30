"use client";
import { useEffect, useState } from "react";
import Icon from "./Icon";
import { useWorkspace } from "./WorkspaceContext";
import type { Accent } from "./accent";
import styles from "./FuelOverview.module.css";

type Overview = {
  from: string; to: string;
  summary: {
    vehiclesReporting: number; avgFuelPct: number | null; fuelInTanksL: number | null; fleetKmPerL: number | null;
    consumedL: number | null; distanceKm: number | null; refuelledL: number; refuelCount: number; lowFuelVehicles: number; sensors: number;
  };
  bands: { key: string; label: string; count: number }[];
  noCapacity: number;
  critical: { sensorId: string; vehicle: string; litres: number | null; pct: number | null; capacity: number | null }[];
  criticalTotal: number;
  eventsByType: Record<string, number>;
  latestEvents: { id: string; type: string; vehicle: string; message: string; time: string }[];
};

const EVENT_LABEL: Record<string, string> = { LOW_FUEL: "Low fuel", FUEL_DRAINAGE: "Confirmed drain", FUEL_REFUEL: "Confirmed refuel" };
const BAND_ACCENT: Record<string, Accent> = { critical: "red", low: "amber", mid: "blue", good: "blue", full: "green" };
const day = (value: Date) => `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, "0")}-${String(value.getDate()).padStart(2, "0")}`;
const fmt = (value: number | null | undefined, digits = 0) => (value == null ? "—" : value.toLocaleString(undefined, { maximumFractionDigits: digits, minimumFractionDigits: digits }));

/** Fuel Hub overview: fleet fuel figures, tank levels, fuel events, critical tanks and latest events for a period. */
export default function FuelOverview() {
  const { scope } = useWorkspace();
  const scopeKey = JSON.stringify(scope ?? null);
  const [from, setFrom] = useState(() => day(new Date(Date.now() - 29 * 86400000)));
  const [to, setTo] = useState(() => day(new Date()));
  const [data, setData] = useState<Overview | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const controller = new AbortController();
    // Local calendar days → instants; "to" is exclusive (start of the day after).
    const end = new Date(`${to}T00:00:00`);
    end.setDate(end.getDate() + 1);
    const query = new URLSearchParams({ from: new Date(`${from}T00:00:00`).toISOString(), to: end.toISOString() });
    (JSON.parse(scopeKey) as string[] | null)?.forEach((id) => query.append("organisationId", id));
    const start = window.setTimeout(async () => {
      setLoading(true);
      try {
        const response = await fetch(`/api/fuel/overview?${query}`, { cache: "no-store", signal: controller.signal });
        const body = await response.json().catch(() => null) as (Overview & { message?: string }) | null;
        if (controller.signal.aborted) return;
        if (!response.ok || !body?.summary) { setError(body?.message ?? "Fuel figures could not be loaded."); return; }
        setData(body);
        setError("");
      } catch {
        if (!controller.signal.aborted) setError("Fuel figures could not be loaded.");
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }, 0);
    return () => { window.clearTimeout(start); controller.abort(); };
  }, [from, to, scopeKey]);

  const s = data?.summary;
  const cards: { label: string; value: string; sub?: string; accent: Accent; icon: string }[] = [
    { label: "Vehicles reporting", value: s ? String(s.vehiclesReporting) : "…", sub: s ? `${s.sensors} fuel sensor${s.sensors === 1 ? "" : "s"}` : undefined, accent: "blue", icon: "truck" },
    { label: "Avg fuel %", value: s ? (s.avgFuelPct == null ? "—" : `${fmt(s.avgFuelPct, 1)}%`) : "…", sub: s && s.lowFuelVehicles ? `${s.lowFuelVehicles} below 15%` : undefined, accent: "teal", icon: "fuel" },
    { label: "Fuel in tanks (L)", value: s ? fmt(s.fuelInTanksL) : "…", sub: "Current fleet stock", accent: "violet", icon: "fuel" },
    { label: "Fleet km/L", value: s ? fmt(s.fleetKmPerL, 2) : "…", sub: s ? s.distanceKm == null || s.consumedL == null ? "Needs distance and fuel used in this period" : `${fmt(s.distanceKm)} km on ${fmt(s.consumedL)} L in this period` : undefined, accent: "green", icon: "activity" },
    { label: "Refuelled (L)", value: s ? fmt(s.refuelledL) : "…", sub: s ? `${s.refuelCount} refuel${s.refuelCount === 1 ? "" : "s"} in this period` : undefined, accent: "amber", icon: "history" },
  ];
  const maxBand = Math.max(1, ...(data?.bands ?? []).map((band) => band.count));
  const events = Object.entries(data?.eventsByType ?? {});
  const maxEvent = Math.max(1, ...events.map(([, count]) => count));

  return (
    <div className={styles.wrap}>
      {error && <p className="st-error" role="alert">{error}</p>}
      <section className="st-kpi-strip" aria-label="Fuel summary" style={{ "--kpi-count": cards.length } as React.CSSProperties}>
        {cards.map((card) => (
          <div key={card.label} className={`st-kpi-card${loading && !data ? " is-loading" : ""}`} data-accent={card.accent}>
            <span className="st-kpi-card-icon" aria-hidden="true"><Icon name={card.icon} size={18} /></span>
            <span className="st-kpi-card-text">
              <small>{card.label}</small>
              <strong>{card.value}</strong>
              {card.sub && <em className={styles.sub}>{card.sub}</em>}
            </span>
          </div>
        ))}
      </section>

      <div className={styles.period}>
        <label className="st-field"><span>Events from</span><input className="st-input" type="date" value={from} max={to} onChange={(event) => event.target.value && setFrom(event.target.value)} /></label>
        <label className="st-field"><span>To</span><input className="st-input" type="date" value={to} min={from} max={day(new Date())} onChange={(event) => event.target.value && setTo(event.target.value)} /></label>
        <p className={styles.muted}>Consumption, km/L, refuels and events use this period. Tank levels are the latest readings.</p>
      </div>

      <div className={styles.grid}>
        <section className={styles.panel} data-accent="blue">
          <h3>Tank levels</h3>
          {data && data.bands.some((band) => band.count) ? (
            <div className={styles.bars}>
              {data.bands.map((band) => (
                <div key={band.key} className={styles.barRow} data-accent={BAND_ACCENT[band.key]}>
                  <span>{band.label}</span>
                  <span className={styles.track}><i style={{ width: `${(band.count / maxBand) * 100}%` }} /></span>
                  <b>{band.count}</b>
                </div>
              ))}
            </div>
          ) : <p className={styles.muted}>No fuel readings yet.</p>}
          {data && data.noCapacity > 0 && <p className={styles.muted}>{data.noCapacity} sensor{data.noCapacity === 1 ? " has" : "s have"} no tank size, so no percentage.</p>}
        </section>

        <section className={styles.panel} data-accent="red">
          <h3>Fuel events</h3>
          {events.length ? (
            <div className={styles.bars}>
              {events.map(([type, count]) => (
                <div key={type} className={styles.barRow} data-accent={type === "FUEL_DRAINAGE" ? "red" : "amber"}>
                  <span>{EVENT_LABEL[type] ?? type}</span>
                  <span className={styles.track}><i style={{ width: `${(count / maxEvent) * 100}%` }} /></span>
                  <b>{count}</b>
                </div>
              ))}
            </div>
          ) : <p className={styles.muted}>No fuel events in this period.</p>}
        </section>

        <section className={styles.panel} data-accent="amber">
          <h3>Critical &amp; low fuel <small>{data ? `${data.criticalTotal} below 30%` : ""}</small></h3>
          {data?.critical.length ? (
            <ul className={styles.list}>
              {data.critical.map((row) => (
                <li key={row.sensorId}>
                  <span className={styles.listHead}><b>{row.vehicle}</b><span className="st-status-badge" data-tone={(row.pct ?? 0) < 15 ? "bad" : "warn"}><i aria-hidden="true" />{(row.pct ?? 0) < 15 ? "Critical" : "Low"}</span></span>
                  <span className={styles.meter} data-accent={(row.pct ?? 0) < 15 ? "red" : "amber"}><i style={{ width: `${Math.max(2, row.pct ?? 0)}%` }} /></span>
                  <small>{fmt(row.litres)} L · {fmt(row.pct, 0)}%{row.capacity ? ` of ${fmt(row.capacity)} L` : ""}</small>
                </li>
              ))}
            </ul>
          ) : <p className={styles.muted}>No vehicles below 30%.</p>}
        </section>

        <section className={styles.panel} data-accent="violet">
          <h3>Latest events</h3>
          {data?.latestEvents.length ? (
            <ul className={styles.list}>
              {data.latestEvents.map((event) => (
                <li key={event.id}>
                  <span className={styles.listHead}><b>{EVENT_LABEL[event.type] ?? event.type} · {event.vehicle}</b><time>{new Date(event.time).toLocaleString([], { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" })}</time></span>
                  {event.message && <small>{event.message}</small>}
                </li>
              ))}
            </ul>
          ) : <p className={styles.muted}>No fuel events in this period.</p>}
        </section>
      </div>
    </div>
  );
}
