"use client";
import { useEffect, useState, type ReactNode } from "react";
import { Area, AreaChart, Bar, BarChart, CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey } from "@/lib/scopedReadCache";
import { useWorkspace } from "./WorkspaceContext";
import styles from "./FleetTrends.module.css";

type Day = { date: string; onTripKm: number; offTripKm: number; trips: number; incidents: number };
type Trends = { measured: boolean; days: Day[]; incidents: { type: string; count: number }[] };

const PERIODS = [7, 15, 30];
const SHOWN_TYPES = 6;
const AXIS = { fill: "var(--st-muted)", fontSize: 11 };
const TOOLTIP = { background: "var(--st-surface)", border: "1px solid var(--st-line)", borderRadius: 8, color: "var(--st-ink)", fontSize: 12 };
const LABELS: Record<string, string> = {
  OVERSPEED: "Overspeeding", HARSH_BRAKE: "Sudden braking", HARSH_ACCEL: "Sudden acceleration", HARSH_CORNERING: "Sharp turn",
  IDLE_EXCEEDED: "Long idling", CRASH: "Crash", IMPACT: "Impact", SOS: "SOS", VIDEO_FORWARD_COLLISION: "Forward collision warning",
  VIDEO_LANE_DEPARTURE: "Lane departure", VIDEO_TAILGATING: "Tailgating", VIDEO_PEDESTRIAN_COLLISION: "Pedestrian collision warning",
  VIDEO_DRIVER_FATIGUE: "Driver fatigue", VIDEO_DRIVER_DISTRACTION: "Driver distracted", VIDEO_PHONE_USE: "Phone use",
  VIDEO_SMOKING: "Smoking", VIDEO_SEATBELT: "Seat belt",
};
const km = (value: number) => `${value.toLocaleString(undefined, { maximumFractionDigits: 1 })} km`;
/** The server sends local calendar dates, so they are never shifted by a time zone here. */
const dayLabel = (date: string) => new Date(`${date}T12:00:00`).toLocaleDateString(undefined, { day: "numeric", month: "short" });

function Card({ title, note, total, empty, children }: { title: string; note: string; total?: string; empty?: string; children: ReactNode }) {
  return (
    <article className={`st-card ${styles.card}`}>
      <header className={styles.title}><div><h3>{title}</h3><p>{note}</p></div>{total && <strong>{total}</strong>}</header>
      {empty ? <p className={styles.empty} role="status">{empty}</p> : children}
    </article>
  );
}

/** Distance, trips and driving events per day. `compact` shows the two charts the dashboard needs. */
export default function FleetTrends({ revision, compact = false }: { revision: number; compact?: boolean }) {
  const { account, scope } = useWorkspace();
  const [days, setDays] = useState(PERIODS[0]);
  const context = `${scopedReadKey(account, scope, "fleet-trends")}:${days}`;
  const scopeKey = scope === null ? "all" : [...scope].sort().join(",");
  const [result, setResult] = useState<{ context: string; data?: Trends; error?: string } | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      if (scopeKey === "") { setResult({ context, data: { measured: false, days: [], incidents: [] } }); return; }
      const params = new URLSearchParams({ days: String(days), timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC" });
      if (scopeKey !== "all") scopeKey.split(",").forEach((id) => params.append("organisationId", id));
      const url = `/api/dashboard/trends?${params}`;
      try {
        const data = await scopedJsonRead<Trends>(url, context + url, controller.signal);
        if (!Array.isArray(data.days) || !Array.isArray(data.incidents)) throw Error("Trends returned an invalid response.");
        if (!controller.signal.aborted) setResult({ context, data });
      } catch (cause) {
        if (!controller.signal.aborted) setResult((previous) => ({ context, data: previous?.context === context ? previous.data : undefined, error: cause instanceof Error ? cause.message : "Trends are temporarily unavailable." }));
      }
    }
    const timer = setTimeout(() => void load(), 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [context, scopeKey, days, revision]);

  const current = result?.context === context ? result : null, data = current?.data;
  const waiting = data ? "" : current?.error ?? "Loading…";
  const rows = (data?.days ?? []).map((day) => {
    const distance = day.onTripKm + day.offTripKm;
    // A rate over a few hundred metres is noise, so very short days have none.
    return { ...day, label: dayLabel(day.date), distance, rate: distance >= 1 ? Math.round((day.incidents / distance) * 1000) / 10 : null };
  });
  const sum = (pick: (row: (typeof rows)[number]) => number) => rows.reduce((total, row) => total + pick(row), 0);
  const on = sum((row) => row.onTripKm), off = sum((row) => row.offTripKm), trips = sum((row) => row.trips);
  const events = (data?.incidents ?? []).reduce((total, item) => total + item.count, 0);
  const noDistance = waiting || (data?.measured ? "" : "No vehicle reported a distance in this period.");
  const noEvents = waiting || (events ? "" : "No driving events in this period.");
  const range = rows.length ? `${rows[0].label} – ${rows[rows.length - 1].label}` : `Last ${days} days`;
  const listed = (data?.incidents ?? []).slice(0, SHOWN_TYPES), hidden = (data?.incidents.length ?? 0) - listed.length;

  const x = <XAxis dataKey="label" tick={AXIS} axisLine={false} tickLine={false} minTickGap={14} />;
  const y = <YAxis tick={AXIS} axisLine={false} tickLine={false} width={40} />;
  const lines = <CartesianGrid strokeDasharray="3 3" stroke="var(--st-line)" vertical={false} />;

  return (
    <section aria-label="Distance and driving">
      <div className={compact ? `${styles.head} ${styles.inline}` : styles.head}>
        {!compact && <h2>Distance and driving</h2>}
        <div className={`st-tabs ${styles.periods}`} role="group" aria-label="Period">
          {PERIODS.map((value) => <button key={value} type="button" aria-pressed={days === value} className={days === value ? "is-active" : undefined} onClick={() => setDays(value)}>{value}D</button>)}
        </div>
      </div>
      <div className={styles.grid}>
        <Card title="On trip v/s off trip distance" note={range} total={noDistance ? undefined : km(on + off)} empty={noDistance}>
          <div className={styles.plot}>
            <ResponsiveContainer width="100%" height="100%" minHeight={200}>
              <BarChart data={rows} barGap={2} accessibilityLayer>
                {lines}{x}{y}
                <Tooltip cursor={{ fill: "var(--st-soft)" }} contentStyle={TOOLTIP} itemStyle={{ color: "var(--st-ink)" }} formatter={(value) => km(Number(value))} />
                <Bar dataKey="onTripKm" name="On trip" fill="var(--st-blue)" radius={[4, 4, 0, 0]} maxBarSize={18} />
                <Bar dataKey="offTripKm" name="Off trip" fill="var(--st-amber)" radius={[4, 4, 0, 0]} maxBarSize={18} />
              </BarChart>
            </ResponsiveContainer>
          </div>
          <ul className={styles.legend}>
            <li><i style={{ background: "var(--st-blue)" }} />On trip<strong>{km(on)}</strong></li>
            <li><i style={{ background: "var(--st-amber)" }} />Off trip<strong>{km(off)}</strong></li>
            <li>Trips<strong>{trips.toLocaleString()}</strong></li>
          </ul>
        </Card>
        <Card title="Driving events" note={range} total={noEvents ? undefined : events.toLocaleString()} empty={noEvents}>
          <ul className={styles.bars}>
            {listed.map((item) => (
              <li key={item.type}>
                <span>{LABELS[item.type] ?? item.type.replaceAll("_", " ").toLowerCase()}</span>
                <strong>{item.count.toLocaleString()}<small>{Math.round((item.count / events) * 100)}%</small></strong>
                <i aria-hidden="true"><b style={{ width: `${(item.count / listed[0].count) * 100}%` }} /></i>
              </li>
            ))}
          </ul>
          {hidden > 0 && <ul className={styles.legend}><li>and {hidden} more {hidden === 1 ? "type" : "types"}</li></ul>}
        </Card>
        {!compact && <>
          <Card title="Distance travelled" note={range} total={noDistance ? undefined : km(on + off)} empty={noDistance}>
            <div className={styles.plot}>
              <ResponsiveContainer width="100%" height="100%" minHeight={200}>
                <AreaChart data={rows} accessibilityLayer>
                  {lines}{x}{y}
                  <Tooltip contentStyle={TOOLTIP} itemStyle={{ color: "var(--st-ink)" }} formatter={(value) => km(Number(value))} />
                  <Area type="monotone" dataKey="distance" name="Distance" stroke="var(--st-blue)" strokeWidth={2} fill="var(--st-blue)" fillOpacity={0.14} />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          </Card>
          <Card title="Driving events per 100 km" note={range} total={noEvents || noDistance || on + off < 1 ? undefined : ((events / (on + off)) * 100).toLocaleString(undefined, { maximumFractionDigits: 1 })} empty={noDistance || noEvents}>
            <div className={styles.plot}>
              <ResponsiveContainer width="100%" height="100%" minHeight={200}>
                <LineChart data={rows} accessibilityLayer>
                  {lines}{x}{y}
                  <Tooltip contentStyle={TOOLTIP} itemStyle={{ color: "var(--st-ink)" }} />
                  <Line type="monotone" dataKey="rate" name="Events per 100 km" stroke="var(--st-red)" strokeWidth={2} dot={{ r: 3 }} connectNulls />
                </LineChart>
              </ResponsiveContainer>
            </div>
          </Card>
        </>}
      </div>
    </section>
  );
}
