"use client";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { FiDroplet, FiTrendingDown, FiTrendingUp, FiActivity, FiAlertTriangle } from "react-icons/fi";
import { rowsFrom, numeric, type DataRow } from "./data";
import PeriodPicker, { periodFor, type Period } from "./PeriodPicker";
import styles from "./MapFuelPanel.module.css";

const REFUEL_L = 5, DRAIN_L = 8;
type Reading = { time: number; litres: number | null; percent: number | null };

/** Live-map fuel panel: current level, period consumption, refuels and drains, and the recorded level chart. */
export default function MapFuelPanel({ deviceId, latest }: { deviceId: string; latest: DataRow | null }) {
  const [period, setPeriod] = useState<Period>(() => periodFor("24h"));
  const [rows, setRows] = useState<DataRow[]>([]), [loading, setLoading] = useState(true), [error, setError] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      setLoading(true);
      fetch("/api/telemetry?" + new URLSearchParams({ type: "fuel-history", deviceId, from: period.from, to: period.to }), { cache: "no-store", signal: controller.signal })
        .then(async (response) => { if (!response.ok) throw Error("Fuel readings are not available for this vehicle."); return response.json(); })
        .then((data) => { setRows(rowsFrom(data)); setError(""); })
        .catch((cause) => { if (cause.name !== "AbortError") setError(cause.message); })
        .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 0);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [deviceId, period]);

  const readings = useMemo<Reading[]>(() => rows
    .map((row) => ({ time: new Date(String(row.eventTime ?? row.receivedAt ?? "")).getTime(), litres: numeric(row.fuelLiters), percent: numeric(row.fuelLevelPct) }))
    .filter((row) => Number.isFinite(row.time) && (row.litres !== null || row.percent !== null))
    .sort((a, b) => a.time - b.time), [rows]);
  const unit = readings.some((row) => row.litres !== null) ? "L" : "%";
  const values = readings.map((row) => (unit === "L" ? row.litres : row.percent)).filter((value): value is number => value !== null);
  const events = useMemo(() => {
    let used = 0, refuels = 0, drains = 0;
    const marks: { index: number; kind: "refuel" | "drain" }[] = [];
    for (let i = 1; i < values.length; i++) {
      const delta = values[i] - values[i - 1];
      const step = unit === "L" ? 1 : 0.5;
      if (delta >= (unit === "L" ? REFUEL_L : 5)) { refuels++; marks.push({ index: i, kind: "refuel" }); }
      else if (delta <= -(unit === "L" ? DRAIN_L : 8)) { drains++; marks.push({ index: i, kind: "drain" }); }
      else if (delta < -step / 10) used -= delta;
    }
    return { used, refuels, drains, marks };
  }, [values, unit]);

  const level = numeric(latest?.fuelLevelPct), litres = numeric(latest?.fuelLiters);
  const min = values.length ? Math.min(...values) : 0, max = values.length ? Math.max(...values) : 1;
  const span = Math.max(1, max - min);
  const W = 320, H = 140, pad = 6;
  const x = (i: number) => (values.length > 1 ? (i / (values.length - 1)) * W : W / 2);
  const y = (v: number) => pad + (1 - (v - min) / span) * (H - pad * 2);
  const line = values.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(" ");
  const fmt = (time: number) => new Date(time).toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });

  return (
    <div className={styles.panel}>
      <PeriodPicker value={period} onChange={setPeriod} label="Fuel period" />
      <div className={styles.tiles}>
        <div className={styles.tile} data-hue="teal">
          <span><FiDroplet aria-hidden="true" />Fuel level</span>
          <strong>{level != null ? `${Math.round(level)}%` : "—"}</strong>
          <i className={styles.gauge} aria-hidden="true"><b style={{ width: `${Math.max(0, Math.min(100, level ?? 0))}%` }} data-low={level != null && level < 15 || undefined} /></i>
        </div>
        <div className={styles.tile} data-hue="blue">
          <span><FiActivity aria-hidden="true" />In tank</span>
          <strong>{litres != null ? `${litres.toFixed(0)} L` : "—"}</strong>
          <small>{latest?.eventTime ? `Read ${fmt(new Date(String(latest.eventTime)).getTime())}` : "No reading yet"}</small>
        </div>
        <div className={styles.tile} data-hue="indigo">
          <span><FiTrendingDown aria-hidden="true" />Used</span>
          <strong>{values.length > 1 ? `${events.used.toFixed(unit === "L" ? 1 : 0)} ${unit}` : "—"}</strong>
          <small>In this period</small>
        </div>
        <div className={styles.tile} data-hue={events.drains ? "red" : "green"}>
          <span>{events.drains ? <FiAlertTriangle aria-hidden="true" /> : <FiTrendingUp aria-hidden="true" />}Refuels · drains</span>
          <strong>{values.length > 1 ? `${events.refuels} · ${events.drains}` : "—"}</strong>
          <small>Steps over {unit === "L" ? `${REFUEL_L} L / ${DRAIN_L} L` : "5% / 8%"}</small>
        </div>
      </div>

      <section className={styles.chart} aria-busy={loading}>
        <header><strong>Recorded level</strong>{values.length > 1 && <span>{min.toFixed(0)}–{max.toFixed(0)} {unit}</span>}</header>
        {loading ? (
          <div className={styles.skeleton} aria-label="Loading readings" />
        ) : error ? (
          <p className={styles.empty} role="status">{error}</p>
        ) : values.length > 1 ? (
          <>
            <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={`Recorded fuel in ${unit === "L" ? "litres" : "percent"}`} preserveAspectRatio="none">
              <defs><linearGradient id="st-fuel-fill" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stopColor="var(--st-blue)" stopOpacity="0.28" /><stop offset="100%" stopColor="var(--st-blue)" stopOpacity="0" /></linearGradient></defs>
              {[0.25, 0.5, 0.75].map((f) => <line key={f} x1="0" x2={W} y1={H * f} y2={H * f} stroke="var(--st-line)" strokeDasharray="3 4" />)}
              <polygon points={`0,${H} ${line} ${W},${H}`} fill="url(#st-fuel-fill)" />
              <polyline points={line} fill="none" stroke="var(--st-blue)" strokeWidth="2" vectorEffect="non-scaling-stroke" strokeLinejoin="round" />
              {events.marks.map((mark) => <circle key={mark.index} cx={x(mark.index)} cy={y(values[mark.index])} r="4" fill={mark.kind === "refuel" ? "var(--st-green)" : "var(--st-red)"} stroke="var(--st-surface)" strokeWidth="1.5" />)}
            </svg>
            <div className={styles.axis}><span>{fmt(readings[0].time)}</span><span>{fmt(readings[readings.length - 1].time)}</span></div>
          </>
        ) : (
          <div className={styles.empty}>
            <FiDroplet aria-hidden="true" />
            <strong>No fuel readings in this period</strong>
            <p>Readings appear once a fuel sensor reports for this vehicle. Try a longer period, or check the sensor setup.</p>
            <Link className="st-link" href="/app/fuel/sensors">Fuel sensors</Link>
          </div>
        )}
      </section>
      <p className={styles.note}>Green marks refuels, red marks sudden drops. Check the vehicle&apos;s location before treating a drop as theft.</p>
    </div>
  );
}
