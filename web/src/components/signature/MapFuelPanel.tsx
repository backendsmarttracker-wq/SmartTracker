"use client";
import Link from "next/link";
import { useEffect, useState } from "react";
import { FiDroplet, FiActivity } from "react-icons/fi";
import type { DataRow } from "./data";
import PeriodPicker, { periodFor, type Period } from "./PeriodPicker";
import styles from "./MapFuelPanel.module.css";
type Snapshot = { fuelLevelPct: number | null; fuelLiters: number | null; tankCapacityLiters: number | null; state: string; stale: boolean; eventTime: string | null };
type Reading = { eventTime: string; fuelLiters: number | null };
type View = { snapshot: Snapshot; consumedLiters: number | null; refuelCount: number; drainCount: number; events: { id: string; type: string; status: string; confirmedLiters: number | null; time: string }[]; tanks: { id: string; name: string; readings: Reading[]; truncated: boolean; configurationAt: string | null; subtractDrains: boolean }[] };
/** Current stock, chart and accounting all come from the same scoped backend fuel services. */
export default function MapFuelPanel({ deviceId, latest }: { deviceId: string; latest: DataRow | null }) {
  const [period, setPeriod] = useState<Period>(() => periodFor("24h")), [data, setData] = useState<View | null>(null);
  const [tank, setTank] = useState(""), [error, setError] = useState(""), [loading, setLoading] = useState(true);
  useEffect(() => {
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      setLoading(true);
      const range=period.key === "custom" ? period : periodFor(period.key);
      fetch(`/api/fuel/vehicles/${encodeURIComponent(deviceId)}?${new URLSearchParams({ from: range.from, to: range.to })}`, { signal: controller.signal, cache: "no-store" })
        .then(async response => { const body = await response.json(); if (!response.ok) throw Error(body.message ?? "Fuel data is unavailable"); return body; })
        .then(body => { if (!controller.signal.aborted) { setData(body); setError(""); } })
        .catch(cause => { if (!controller.signal.aborted) { setData(null); setError(cause.message); } })
        .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 0);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [deviceId, period, latest?.eventTime]);
  const snapshot = data?.snapshot, selected = data?.tanks.find(row => row.id === tank) ?? data?.tanks[0];
  const recorded = [...(selected?.readings ?? [])].sort((a,b) => Date.parse(a.eventTime)-Date.parse(b.eventTime));
  const readings = recorded.filter(row => row.fuelLiters != null && Number.isFinite(row.fuelLiters));
  const values = readings.map(row => row.fuelLiters!), min = values.length ? Math.min(...values) : 0, max = values.length ? Math.max(...values) : 1;
  const start = readings.length ? Date.parse(readings[0].eventTime) : 0, end = readings.length ? Date.parse(readings.at(-1)!.eventTime) : 1;
  let path = "";
  let previous: Reading | null=null;
  recorded.forEach(row => { if(row.fuelLiters==null||!Number.isFinite(row.fuelLiters)){previous=null;return;} const x = (Date.parse(row.eventTime)-start)/Math.max(1,end-start)*320, y = 134-(row.fuelLiters-min)/Math.max(1,max-min)*128;
    const boundary=selected?.configurationAt ? Date.parse(selected.configurationAt) : null;
    const gap = !previous || Date.parse(row.eventTime)-Date.parse(previous.eventTime)>300000 || boundary!=null&&Date.parse(previous.eventTime)<boundary&&Date.parse(row.eventTime)>=boundary;
    path += `${gap ? "M" : "L"}${x.toFixed(1)},${y.toFixed(1)} `;
    previous=row;
  });
  const number = (value: number | null | undefined, unit: string) => value == null ? "Unavailable" : `${value.toFixed(1)} ${unit}`;
  return <div className={styles.panel}>
    <PeriodPicker value={period} onChange={setPeriod} label="Fuel period" />
    {error && <p className="st-error" role="alert">{error}</p>}
    <div className={styles.tiles}>
      <div className={styles.tile} data-hue="teal"><span><FiDroplet />Fuel level</span><strong>{number(snapshot?.fuelLevelPct,"%")}</strong><i className={styles.gauge}><b style={{ width: `${Math.max(0,Math.min(100,snapshot?.fuelLevelPct ?? 0))}%` }} /></i></div>
      <div className={styles.tile} data-hue="blue"><span><FiActivity />Fuel / capacity</span><strong>{number(snapshot?.fuelLiters,"L")}</strong><small>Capacity: {number(snapshot?.tankCapacityLiters,"L")}</small></div>
      <div className={styles.tile} data-hue="indigo"><span>Measured use</span><strong>{number(data?.consumedLiters,"L")}</strong><small>Confirmed events and valid coverage</small></div>
      <div className={styles.tile} data-hue="green"><span>Confirmed refuels · drains</span><strong>{data ? `${data.refuelCount} · ${data.drainCount}` : "Unavailable"}</strong><small>Pending and false events excluded</small></div>
    </div>
    {snapshot && <p role="status" className={styles.note}>{snapshot.state === "READY" ? "All configured tank inputs are available." : snapshot.state === "STALE" ? "Fuel readings are stale. Check the tracker before relying on these levels." : "Vehicle fuel is incomplete or not configured. No partial tank total is shown."}{snapshot.eventTime ? ` Last capture: ${new Date(snapshot.eventTime).toLocaleString()}.` : ""}</p>}
    <section className={styles.chart} aria-label="Recorded tank fuel history"><header><strong>Tank level</strong><span>Litres</span></header>
      {(data?.tanks.length ?? 0)>1 && <label>Tank<select value={selected?.id ?? ""} onChange={event => setTank(event.target.value)}>{data?.tanks.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>}
      {loading ? <p role="status">Loading fuel history…</p> : readings.length ? <svg viewBox="0 0 320 140" role="img" aria-label="Recorded fuel levels; reporting gaps are not connected"><path d={path} stroke="var(--st-blue)" strokeWidth="2.5" fill="none" /></svg> : <div className={styles.empty}><FiDroplet /><strong>No recorded fuel levels</strong><Link className="st-link" href="/app/fuel/sensors">Set up fuel inputs</Link></div>}
      {selected?.truncated && <p className={styles.note}>Showing the latest 1,000 readings. Choose a shorter period for full detail.</p>}
      {selected && <p className={styles.note}>{selected.subtractDrains ? "Confirmed drains are excluded from measured engine use." : "This tank’s accounting policy includes confirmed drains in measured fuel use."}</p>}
    </section>
    <p className={styles.note}>A fuel loss does not establish theft. Review candidate events before including them in confirmed totals.</p>
    <Link className="st-link" href="/app/fuel/refuels">Review fuel events</Link>
  </div>;
}
