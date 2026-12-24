"use client";
import Modal from "./Modal";
import Link from "next/link";
import { createElement, useEffect, useMemo, useState, type CSSProperties, type ReactNode } from "react";
import {
  FiAlertCircle,
  FiAlertTriangle,
  FiArrowDown,
  FiArrowUp,
  FiArrowUpRight,
  FiCheck,
  FiChevronLeft,
  FiChevronRight,
  FiDownload,
  FiInfo,
  FiSettings,
  FiX,
} from "react-icons/fi";
import { LuSparkles } from "react-icons/lu";
import { alertIcon } from "@/lib/alertIcon";
import { alertLabel, severityLabel } from "@/lib/alertLabel";
import PageHeader from "./PageHeader";
import Icon from "./Icon";
import { pageById } from "./navigation";
import { accentIcon, type Accent } from "./accent";
import { useDashboardData, useRecentAlerts, useVideoCameras, type DashboardSnapshot } from "./useDashboardData";
import type { VideoCamera } from "./videoShared";
import FleetTrends from "./FleetTrends";
import { useMileageData } from "./useMileageData";
import { CustomRange } from "./PeriodPicker";
import { useWorkspace } from "./WorkspaceContext";
import { canReadModule, canReadFleetInsights } from "./access";
import {
  read,
  numeric,
  rowsFrom,
  textOf,
  csvDownload,
  type DataRow,
} from "./data";
import styles from "./Dashboard.module.css";

const WIDGETS = [
  ["motion", "Fleet motion", "activity", "green"],
  ["fuel", "Fuel snapshot", "fuel", "teal"],
  ["video", "Video snapshot", "video", "red"],
  ["trends", "Distance and driving", "chart", "blue"],
  ["connectivity", "Status charts", "dashboard", "blue"],
  ["drivers", "Driver intelligence", "users", "violet"],
  ["telemetry", "Telemetry", "activity", "blue"],
  ["activity", "Recent activity", "history", "amber"],
  ["mileage", "Mileage by vehicle", "truck", "green"],
] as const;
type Layout = { order: string[]; hidden: string[] };
const DEFAULT: Layout = { order: WIDGETS.map(([id]) => id), hidden: [] };
function Donut({
  label,
  values,
  accent,
  ready,
}: {
  label: string;
  values: { label: string; value: number; color: string }[];
  accent?: Accent;
  /** False until the figures arrive, so an unloaded chart does not read as zero devices. */
  ready: boolean;
}) {
  const total = values.reduce((sum, item) => sum + item.value, 0);
  return (
    <article className={`st-card ${styles.chartCard}`} data-accent={accent}>
      <div className="st-card-head">
        <h2>{label}</h2>
      </div>
      <div className="st-donut">
        <div className="st-donut-chart">
          <svg viewBox="0 0 140 140" aria-label={label} role="img">
            <circle
              cx="70"
              cy="70"
              r="52"
              stroke="var(--st-line)"
              strokeWidth="20"
              fill="none"
            />
            {values.map((item, index) => {
              const length = total ? (item.value / total) * 326.73 : 0,
                start = total
                  ? (values
                      .slice(0, index)
                      .reduce((sum, segment) => sum + segment.value, 0) /
                      total) *
                    326.73
                  : 0;
              return (
                <circle
                  key={item.label}
                  cx="70"
                  cy="70"
                  r="52"
                  fill="none"
                  stroke={item.color}
                  strokeWidth="20"
                  strokeDasharray={`${length} ${326.73 - length}`}
                  strokeDashoffset={-start}
                  transform="rotate(-90 70 70)"
                />
              );
            })}
          </svg>
          <span>
            <strong>{ready ? total : "—"}</strong>
            <small>devices</small>
          </span>
        </div>
        <div className="st-chart-legend">
          {values.map((item) => (
            <div key={item.label}>
              <i style={{ background: item.color }} />
              <span>{item.label}</span>
              <strong>{ready ? item.value : "—"}</strong>
              <small>
                {ready ? `${total ? Math.round((item.value / total) * 100) : 0}%` : ""}
              </small>
            </div>
          ))}
        </div>
      </div>
    </article>
  );
}
function Band({
  items,
}: {
  items: {
    label: string;
    value: ReactNode;
    note?: string;
    href?: string;
    action?: boolean;
    accent?: Accent;
    icon?: string;
  }[];
}) {
  return (
    <div className={`st-band ${styles.band}`}>
      {items.map((item) => {
        const body = (
          <>
            {item.action ? (
              <>
                {item.accent && (
                  <i className="st-accent-chip" aria-hidden="true">
                    <Icon name={item.icon ?? accentIcon[item.accent]} size={16} />
                  </i>
                )}
                <strong>{item.label}</strong>
                <span>{item.value}</span>
                <FiArrowUpRight
                  className="st-band-action-arrow"
                  aria-hidden="true"
                />
              </>
            ) : (
              <>
                {item.accent && (
                  <i className="st-accent-chip" aria-hidden="true">
                    <Icon name={item.icon ?? accentIcon[item.accent]} size={16} />
                  </i>
                )}
                <span>{item.label}</span>
                <strong>{item.value}{item.note && <small className={styles.note}>{item.note}</small>}</strong>
              </>
            )}
          </>
        );
        return item.href ? (
          <Link
            href={item.href}
            key={item.label}
            className={item.action ? `st-band-action ${styles.action}` : undefined}
            data-accent={item.accent}
          >
            {body}
          </Link>
        ) : (
          <div key={item.label} data-accent={item.accent}>{body}</div>
        );
      })}
    </div>
  );
}
const PAGE_ROWS = 6;
/** Card footer shared by the paged dashboard lists: "1–6 of 24", an optional note, and previous/next. `page` is zero-based. */
function Pager({ page, total, noun, loaded, note, onPage }: { page: number; total: number; noun: string; loaded: boolean; note?: string; onPage: (page: number) => void }) {
  const last = Math.min(total, (page + 1) * PAGE_ROWS);
  return (
    <div className={`st-table-footer ${styles.footer}`}>
      <span>
        {!loaded ? "—" : total ? `${(page * PAGE_ROWS + 1).toLocaleString()}–${last.toLocaleString()} of ${total.toLocaleString()}` : `0 ${noun}`}
        {note && <small title={note}> · {note}</small>}
      </span>
      <div className="st-pagination">
        <button type="button" aria-label={`Previous ${noun}`} title="Previous" disabled={page <= 0} onClick={() => onPage(page - 1)}><FiChevronLeft aria-hidden="true" /></button>
        <button type="button" aria-label={`Next ${noun}`} title="Next" disabled={last >= total} onClick={() => onPage(page + 1)}><FiChevronRight aria-hidden="true" /></button>
      </div>
    </div>
  );
}
type FeedItem = { id: string; tone: Accent; icon: ReactNode; severity?: string; title: string; detail: string; href?: string; end: ReactNode };
/** One activity card. Both cards get the same `slots`, so they keep one height on every page. */
function FeedCard({ title, link, accent, items, slots, paged, state, footer }: { title: string; link: ReactNode; accent: Accent; items: FeedItem[]; slots: number; paged: boolean; state: { loading: boolean; empty: ReactNode }; footer: ReactNode }) {
  return (
    <article className={`st-card ${styles.feedCard}`} data-accent={accent} style={{ "--slots": slots } as CSSProperties}>
      <div className="st-card-head"><h2>{title}</h2>{link}</div>
      {items.length ? (
        <ul className={styles.feed} data-paged={paged || undefined}>
          {items.map((item) => {
            const text = <><strong title={item.title}>{item.title}</strong><small title={item.detail}>{item.detail}</small></>;
            return (
              <li key={item.id} data-accent={item.tone}>
                <span className={styles.tone} title={item.severity && `${item.severity} severity`}>{item.icon}{item.severity && <span className={styles.hidden}>{item.severity} severity</span>}</span>
                {item.href ? <Link href={item.href} className={styles.feedText}>{text}</Link> : <div className={styles.feedText}>{text}</div>}
                {item.end}
              </li>
            );
          })}
        </ul>
      ) : state.loading ? (
        <div className={`${styles.feed} ${styles.skeleton}`} data-paged role="status" aria-label={`Loading ${title.toLowerCase()}`}>{Array.from({ length: slots }, (_, index) => <i key={index} />)}</div>
      ) : (
        <div className={styles.empty} role="status">{state.empty}</div>
      )}
      {footer}
    </article>
  );
}
const severityTone = (value: unknown): Accent => {
  const level = String(value ?? "").toUpperCase();
  return level === "CRITICAL" || level === "HIGH" ? "red" : level === "MEDIUM" ? "amber" : level === "LOW" ? "blue" : "slate";
};
const vehicleOnMap = (id: unknown) => id ? `/app/map?vehicle=${encodeURIComponent(String(id))}` : undefined;
/** The time alone for today; the day as well for anything older. */
function AlertTime({ value }: { value: unknown }) {
  const date = new Date(String(value ?? "")), now = new Date();
  if (!Number.isFinite(date.getTime())) return <span className={styles.time}>—</span>;
  const time = date.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  return (
    <time className={styles.time} dateTime={date.toISOString()} title={date.toLocaleString()}>
      {date.toDateString() !== now.toDateString() && <span>{date.toLocaleDateString([], { day: "numeric", month: "short", year: date.getFullYear() === now.getFullYear() ? undefined : "numeric" })}</span>}
      {time}
    </time>
  );
}
function insightItem(row: DataRow): FeedItem {
  const title = textOf(row.title, "Fleet insight"), detail = textOf(row.summary, textOf(row.entityName)), tone = severityTone(row.severity);
  return {
    id: String(row.id), tone, title, detail,
    severity: row.severity ? severityLabel(row.severity) : undefined,
    icon: tone === "red" ? <FiAlertTriangle aria-hidden="true" /> : tone === "amber" ? <FiAlertCircle aria-hidden="true" /> : <FiInfo aria-hidden="true" />,
    href: String(row.entityType ?? "").toUpperCase() === "VEHICLE" ? vehicleOnMap(row.entityId) : undefined,
    end: (
      <button
        type="button"
        className={`st-icon-button ${styles.ask}`}
        aria-label={`Ask AI Assistant about: ${title}. ${detail}`}
        title="Ask AI Assistant"
        onClick={() => window.dispatchEvent(new CustomEvent("fleet-ai:ask", { detail: { question: `Explain this fleet insight: ${title}. ${detail}` } }))}
      >
        <LuSparkles aria-hidden="true" />
      </button>
    ),
  };
}
function alertItem(row: DataRow): FeedItem {
  const type = read(row, "alertType", "type"), label = alertLabel(type), title = textOf(row.message, label);
  return {
    id: String(row.id), tone: severityTone(row.severity), title,
    detail: textOf(row.vehicle, title === label ? "Open on the map" : label),
    severity: row.severity ? severityLabel(row.severity) : undefined,
    icon: createElement(alertIcon(type), { "aria-hidden": true }),
    href: vehicleOnMap(row.deviceId),
    end: <AlertTime value={row.alertTime} />,
  };
}
/** Fleet insights beside the alert feed: same rows, same page size, same height. */
function Activity({ fleet, revision, insightsAllowed }: { fleet: { snapshot: DashboardSnapshot | null; insights: DataRow | null; insightsUnavailable: boolean }; revision: number; insightsAllowed: boolean }) {
  const [insightPage, setInsightPage] = useState(0), [alertPage, setAlertPage] = useState(0);
  const feed = useRecentAlerts(alertPage, PAGE_ROWS, revision);
  // If the feed cannot be read, the latest alerts in the dashboard snapshot still page, without vehicle names.
  const recent = fleet.snapshot?.recentActivity ?? [], fallback = !feed.loaded && Boolean(feed.error) && recent.length > 0;
  const recentPage = Math.min(alertPage, Math.max(0, Math.ceil(recent.length / PAGE_ROWS) - 1));
  const alerts = fallback ? { rows: recent.slice(recentPage * PAGE_ROWS, (recentPage + 1) * PAGE_ROWS), total: recent.length, page: recentPage } : feed;
  const alertsLoaded = feed.loaded || fallback;

  const insights = rowsFrom(fleet.insights?.topInsights);
  const open = Object.values((fleet.insights?.summary ?? {}) as Record<string, unknown>).reduce<number>((sum, count) => sum + (numeric(count) ?? 0), 0);
  const insightIndex = Math.min(insightPage, Math.max(0, Math.ceil(insights.length / PAGE_ROWS) - 1));
  const insightsLoading = !fleet.insights && !fleet.insightsUnavailable;

  const waiting = (insightsAllowed && insightsLoading) || (!alertsLoaded && !feed.error);
  const slots = waiting ? PAGE_ROWS : Math.max(3, Math.min(PAGE_ROWS, Math.max(alerts.total, insightsAllowed ? insights.length : 0)));
  return (
    <div className={`st-grid${insightsAllowed ? " st-grid-2" : ""}`}>
      {insightsAllowed && (
        <FeedCard
          title="Fleet insights"
          accent="blue"
          link={<Link href="/app/analytics" className="st-link">View all</Link>}
          items={insights.slice(insightIndex * PAGE_ROWS, (insightIndex + 1) * PAGE_ROWS).map(insightItem)}
          slots={slots}
          paged={insights.length > PAGE_ROWS}
          state={{ loading: insightsLoading, empty: fleet.insightsUnavailable ? <><FiAlertCircle aria-hidden="true" /><strong>Fleet insights are unavailable</strong><p>They will return here as soon as they can be read.</p></> : <><FiCheck aria-hidden="true" /><strong>No open insights</strong><p>Nothing in your fleet needs attention.</p></> }}
          footer={<Pager page={insightIndex} total={insights.length} noun="insights" loaded={fleet.insights !== null} note={open > insights.length ? `most severe of ${open.toLocaleString()} open` : undefined} onPage={setInsightPage} />}
        />
      )}
      <FeedCard
        title="Recent activity"
        accent="red"
        link={<Link href="/app/alerts" className="st-link">View alerts</Link>}
        items={alerts.rows.map(alertItem)}
        slots={slots}
        paged={alerts.total > PAGE_ROWS}
        state={{ loading: !alertsLoaded && !feed.error, empty: alertsLoaded ? <><Icon name="bell" size={18} /><strong>No recent alerts</strong><p>New alerts from your vehicles appear here.</p></> : <><FiAlertCircle aria-hidden="true" /><strong>Alerts are unavailable</strong><p>They will return here as soon as they can be read.</p></> }}
        footer={<Pager page={alerts.page} total={alerts.total} noun="alerts" loaded={alertsLoaded} note={fallback ? "latest only" : feed.error && feed.loaded ? "not updated" : undefined} onPage={setAlertPage} />}
      />
    </div>
  );
}
function Mileage({ revision }: { revision: number }) {
  const { scope } = useWorkspace();
  const [period, setPeriod] = useState("Today"),
    [query, setQuery] = useState(""),
    [custom, setCustom] = useState<{ from: string; to: string } | null>(null),
    [page, setPage] = useState(0);
  const dates = useMemo(() => {
    if (period === "Custom" && custom) return custom;
    const end = new Date(revision);
    const start = new Date(end);
    start.setHours(0, 0, 0, 0);
    if (period === "7D") start.setDate(start.getDate() - 6);
    if (period === "30D") start.setDate(start.getDate() - 29);
    return { from: start.toISOString(), to: end.toISOString() };
  }, [period, custom, revision]);
  // One page ahead, so Next is ready before it is pressed.
  const { rows, loading, error, total, retry } = useMileageData(dates, scope, query, period === "Custom" ? `${dates.from}/${dates.to}` : period, (page + 2) * PAGE_ROWS);
  const index = Math.min(page, Math.max(0, Math.ceil(total / PAGE_ROWS) - 1)),
    visible = rows.slice(index * PAGE_ROWS, (index + 1) * PAGE_ROWS),
    max = Math.max(1, ...rows.map((row) => numeric(row.distanceKm) ?? 0));
  return (
    <div className={`st-card ${styles.mileage}`}>
      {/* One header row: period, search and export. A custom range is chosen in a popover. */}
      <div className="st-card-head st-mileage-head">
        <div className="st-tabs" role="group" aria-label="Mileage period">
          {["Today", "7D", "30D"].map((value) => (
            <button
              key={value}
              type="button"
              className={period === value ? "is-active" : ""}
              aria-pressed={period === value}
              onClick={() => { setPeriod(value); setPage(0); }}
            >
              {value}
            </button>
          ))}
          <CustomRange
            value={dates}
            active={period === "Custom"}
            className={`${styles.custom}${period === "Custom" ? " is-active" : ""}`}
            onApply={(range) => { setCustom(range); setPeriod("Custom"); setPage(0); }}
          />
        </div>
        <label className="st-search">
          <Icon name="truck" size={15} />
          <input
            aria-label="Search mileage by vehicle"
            placeholder="Search vehicles"
            value={query}
            maxLength={200}
            onChange={(e) => { setQuery(e.target.value); setPage(0); }}
          />
        </label>
        <div className="st-toolbar-right">
          <button
            type="button"
            className="st-button st-small"
            title={`${rows.length < total ? `Exports the first ${rows.length} of ${total} vehicles, longest distance first. ` : ""}Distance covered: odometer where reported, otherwise GPS`}
            disabled={loading || !rows.length}
            onClick={() =>
              csvDownload(
                "vehicle-mileage.csv",
                ["Vehicle", "Trips", "Distance (km)"],
                rows.map((row) => [
                  row.vehiclePlate ?? row.name,
                  row.tripCount,
                  row.distanceKm,
                ]),
              )
            }
          >
            <FiDownload />
            Export CSV
          </button>
        </div>
      </div>
      <div className={styles.mileageTable} data-paged={loading || total > PAGE_ROWS || undefined}>
        <table className="st-table">
          <colgroup><col /><col className={styles.tripsCol} /><col className={styles.distanceCol} /></colgroup>
          <thead className="sr-only">
            <tr>
              <th>Vehicle</th>
              <th className="st-number">Trips</th>
              <th className="st-number">Distance</th>
            </tr>
          </thead>
          <tbody>
            {!visible.length ? (
              <tr>
                <td colSpan={3} role="status">
                  {error ? <>{error} <button type="button" className="st-button st-small" onClick={retry}>Retry</button></> : loading || total > 0 ? "Loading mileage…" : query.trim() ? "No vehicles match this search." : "No mileage recorded for this scope."}
                </td>
              </tr>
            ) : (
              visible.map((row) => {
                const plate = textOf(row.vehiclePlate ?? row.name), name = String(row.name ?? "").trim();
                return (
                  <tr key={String(row.deviceId)}>
                    <td>
                      <div className={styles.vehicle}>
                        <Link className="st-link" title={plate} href={vehicleOnMap(row.deviceId) ?? "/app/map"}>
                          {plate}
                        </Link>
                        {row.vehiclePlate && name && name.toLowerCase() !== String(row.vehiclePlate).trim().toLowerCase() ? (
                          <small title={name}>{name}</small>
                        ) : null}
                      </div>
                    </td>
                    <td className={`st-number ${styles.trips}`}>{textOf(row.tripCount)}{row.tripCount != null && (Number(row.tripCount) === 1 ? " trip" : " trips")}</td>
                    <td className="st-number">
                      <div className="st-mileage-distance">
                        {row.distanceKm != null && (
                          <i>
                            <span
                              style={{
                                width:
                                  ((numeric(row.distanceKm) ?? 0) / max) * 100 +
                                  "%",
                              }}
                            />
                          </i>
                        )}
                        <strong>
                          {row.distanceKm == null
                            ? "—"
                            : `${Number(row.distanceKm).toLocaleString(undefined, { maximumFractionDigits: 1 })} km`}
                        </strong>
                      </div>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>
      <Pager page={index} total={total} noun="vehicles" loaded={!loading && (rows.length > 0 || !error)} note={error && visible.length ? "not updated" : undefined} onPage={setPage} />
    </div>
  );
}
/** Camera counts from the video hub: how many exist, are connected now, and may stream. */
function VideoSnapshot({ revision, registered }: { revision: number; registered: number | null }) {
  const { cameras, loading } = useVideoCameras(revision);
  const count = (test: (camera: VideoCamera) => boolean) => (cameras ? cameras.filter(test).length : loading ? "…" : "—");
  return (
    <Band
      items={[
        { label: "Cameras", accent: "blue", icon: "camera", value: cameras?.length ?? registered ?? "—", href: "/app/video/cameras" },
        { label: "Connected now", accent: "green", icon: "video", value: count((camera) => camera.online), href: "/app/cctv" },
        { label: "Offline", accent: "red", icon: "alert", value: count((camera) => !camera.online), href: "/app/video" },
        { label: "Licensed for video", accent: "violet", icon: "shield", value: count((camera) => camera.videoLicensed), href: "/app/video/events" },
      ]}
    />
  );
}

export default function Dashboard() {
  const { account } = useWorkspace();
  if (account.roles.includes("PLATFORM_ADMIN")) return <><PageHeader page={pageById("dashboard")!} tenant={false} /><div className="st-grid st-grid-2"><section className="st-card" data-accent="blue"><div className="st-card-head"><h2>Managed accounts</h2></div><div className="st-card-body st-form-stack"><p>View authorised tenants and subaccounts.</p><Link className="st-button st-primary" href="/app/settings/accounts">Open accounts</Link></div></section><section className="st-card" data-accent="violet"><div className="st-card-head"><h2>Licence inventory</h2></div><div className="st-card-body st-form-stack"><p>Manage seats within your delegated account scope.</p><Link className="st-button" href="/app/settings/licences">Open licences</Link></div></section></div></>;
  return <FleetDashboard />;
}
function FleetDashboard() {
  const fleet = useDashboardData(),
    { account, sidebarColour, setSidebarColour } = useWorkspace();
  const [draftSidebar, setDraftSidebar] = useState<"blue" | "white">("white");
  const [layout, setLayout] = useState<Layout>(DEFAULT),
    [draft, setDraft] = useState<Layout | null>(null),
    [arranging, setArranging] = useState(false),
    [drag, setDrag] = useState<string | null>(null),
    [revision, setRevision] = useState(() => Date.now());
  function refresh() {
    fleet.refresh();
    setRevision(Date.now());
  }
  useEffect(() => {
    const tick = () => { if (!document.hidden) setRevision(Date.now()); };
    const timer = setInterval(tick, 30000);
    document.addEventListener("visibilitychange", tick);
    return () => { clearInterval(timer); document.removeEventListener("visibilitychange", tick); };
  }, []);
  const key = "st-dashboard-layout:" + account.id;
  useEffect(() => {
    const timer = setTimeout(() => {
      try {
        const saved = JSON.parse(localStorage.getItem(key) ?? "null");
        if (
          saved &&
          Array.isArray(saved.order) &&
          Array.isArray(saved.hidden)
        ) {
          const valid = DEFAULT.order.filter((id) => saved.order.includes(id));
          setLayout({
            order: [
              ...saved.order.filter((id: string) => valid.includes(id)),
              ...DEFAULT.order.filter((id) => !valid.includes(id)),
            ],
            hidden: saved.hidden.filter((id: string) =>
              DEFAULT.order.includes(id),
            ),
          });
        }
      } catch {
        /* Ignore obsolete display preferences. */
      }
    }, 0);
    return () => clearTimeout(timer);
  }, [key]);
  const snapshot = fleet.snapshot;
  const counts = snapshot?.fleet.motion ?? { moving: 0, idle: 0, stopped: 0, inactive: 0 };
  const seenCount = snapshot?.fleet.reporting ?? 0;
  const fresh = snapshot?.fleet.online ?? 0;
  const fmt = (n: number) =>
    n.toLocaleString(undefined, { maximumFractionDigits: 1 });
  const selectedLayout = draft ?? layout;
  const allowedWidget = (id: string) =>
    canReadModule(
      account,
      id === "fuel" ? "fuel" : id === "video" ? "video" : "control",
    );
  function persist(next: Layout) {
    setLayout(next);
    try {
      localStorage.setItem(key, JSON.stringify(next));
    } catch {
      /* Keep the active layout in memory. */
    }
  }
  function reorder(id: string, direction: number) {
    setDraft((current) => {
      if (!current) return current;
      const order = [...current.order],
        visible = order.filter(allowedWidget),
        position = visible.indexOf(id),
        next = Math.max(0, Math.min(visible.length - 1, position + direction));
      const index = order.indexOf(id),
        target = order.indexOf(visible[next]);
      if (position < 0 || target < 0) return current;
      [order[index], order[target]] = [order[target], order[index]];
      return { ...current, order };
    });
  }
  const widgets: Record<string, ReactNode> = {
    motion: (
      <div className="st-grid st-grid-4">
        {(["moving", "idle", "stopped", "inactive"] as const).map((status) => (
          <Link
            key={status}
            className={`st-kpi st-kpi-${status}`}
            href={`/app/map?status=${status}`}
          >
            <span>
              {status[0].toUpperCase() + status.slice(1)}
              <Icon
                name={
                  status === "moving"
                    ? "activity"
                    : status === "idle"
                      ? "history"
                      : status === "stopped"
                        ? "truck"
                        : "cpu"
                }
              />
            </span>
            <strong>
              {fleet.loading && !snapshot ? "…" : fleet.errors.length && !snapshot ? "—" : counts[status]}
            </strong>
          </Link>
        ))}
      </div>
    ),
    fuel: (
      <Band
        items={[
          {
            label: "Vehicles with fuel data", accent: "blue", icon: "truck",
            value: snapshot?.fuel?.vehicles ?? "—",
            href: "/app/fuel/sensors",
          },
          {
            label: "Average fuel", accent: "teal", icon: "gauge",
            value: snapshot?.fuel?.averagePercent != null
              ? fmt(snapshot.fuel.averagePercent) + "%"
              : "—",
            href: "/app/fuel-monitoring",
          },
          {
            label: "Fuel in tanks", accent: "teal", icon: "fuel",
            value: snapshot?.fuel?.totalLitres != null
              ? fmt(snapshot.fuel.totalLitres) + " L"
              : "—",
          },
          {
            label: "Low fuel vehicles", accent: "red", icon: "alert",
            value: snapshot?.fuel?.averagePercent != null
              ? snapshot.fuel.lowFuel
              : "—",
            note: "below 15%",
            href: "/app/fuel-monitoring",
          },
        ]}
      />
    ),
    connectivity: (
      <div className={`st-grid st-grid-3 ${styles.charts}`}>
        <Donut
          label="Device connectivity"
          ready={snapshot !== null}
          accent="teal"
          values={[
            { label: "Online", value: fresh, color: "#0ea5a4" },
            { label: "Offline", value: seenCount - fresh, color: "#e5484d" },
            {
              label: "Never reported",
              value: snapshot?.fleet.neverReported ?? 0,
              color: "#94a3b8",
            },
          ]}
        />
        <Donut
          label="Fleet motion"
          ready={snapshot !== null}
          accent="green"
          values={[
            { label: "Moving", value: counts.moving, color: "#159957" },
            { label: "Idle", value: counts.idle, color: "#d28b08" },
            { label: "Stopped", value: counts.stopped, color: "#e5484d" },
            { label: "Inactive", value: counts.inactive, color: "#8b5cf6" },
          ]}
        />
        <article className={`st-card ${styles.chartCard}`} data-accent="violet">
          <div className="st-card-head">
            <h2>Driver directory</h2>
            <Link href="/app/drivers" className="st-link">
              Drivers
            </Link>
          </div>
          <div className={styles.directory}>
            <div>
              <strong className="st-large-figure">
                {snapshot?.drivers.total ?? "—"}
              </strong>
              <p>Registered drivers</p>
            </div>
            <dl>
              <div><dt>With a driving score</dt><dd>{snapshot?.drivers.scored ?? "—"}</dd></div>
              <div><dt>Not scored yet</dt><dd>{snapshot ? Math.max(0, snapshot.drivers.total - snapshot.drivers.scored) : "—"}</dd></div>
            </dl>
            <p>Vehicle assignments are managed in the driver directory.</p>
          </div>
        </article>
      </div>
    ),
    drivers: (
      <Band
        items={[
          {
            label: "Scored drivers", accent: "violet", icon: "users",
            value:
              snapshot?.drivers.scored ?? "—",
            href: "/app/drivers",
          },
          {
            label: "Driver performance", accent: "violet", icon: "chart",
            value: "View scores",
            action: true,
            href: "/app/drivers/performance",
          },
          {
            label: "Open alerts", accent: "red", icon: "bell",
            value: snapshot?.openAlerts ?? "—",
            href: "/app/alerts",
          },
          {
            label: "Fleet health score", accent: "green", icon: "shield",
            value:
              fleet.insights?.fleetHealthScore != null
                ? textOf(fleet.insights.fleetHealthScore) + "/100"
                : "—",
            href: "/app/analytics",
          },
        ]}
      />
    ),
    telemetry: (
      <Band
        items={[
          { label: "Reporting vehicles", value: snapshot?.fleet.reporting ?? "—", accent: "blue", icon: "truck" },
          {
            label: "Average speed", accent: "green", icon: "gauge",
            value: snapshot?.fleet.averageSpeedKph != null
              ? fmt(snapshot.fleet.averageSpeedKph) + " km/h"
              : "—",
          },
          {
            label: "Average voltage", accent: "amber", icon: "sensor",
            value: snapshot?.fleet.averageVoltageV != null
              ? fmt(snapshot.fleet.averageVoltageV) + " V"
              : "—",
          },
          {
            label: "Vehicles in fleet", accent: "violet", icon: "cpu",
            value: snapshot?.fleet.total ?? "—",
            href: "/app/map",
          },
        ]}
      />
    ),
    video: <VideoSnapshot revision={revision} registered={snapshot?.cameras ?? null} />,
    trends: <FleetTrends revision={revision} compact />,
    activity: (
      <Activity fleet={fleet} revision={revision} insightsAllowed={canReadFleetInsights(account)} />
    ),
    mileage: <Mileage revision={revision} />,
  };
  return (
    <>
      <PageHeader
        page={pageById("dashboard")!}
        onRefresh={refresh}
        actions={
          <>
            <button
              className="st-button"
              onClick={() => {
                setDraftSidebar(sidebarColour);
                setDraft({
                  order: [...layout.order],
                  hidden: [...layout.hidden],
                });
                setArranging(true);
              }}
            >
              <Icon name="layers" size={15} />
              Arrange
            </button>
            <button
              className="st-button st-primary"
              onClick={() => {
                setDraftSidebar(sidebarColour);
                setDraft({
                  order: [...layout.order],
                  hidden: [...layout.hidden],
                });
                setArranging(false);
              }}
            >
              <FiSettings />
              Customize
            </button>
          </>
        }
      />
      {fleet.errors.length > 0 && (
        <div className="st-error" role="status">
          {fleet.errors.join(" · ")}. <button onClick={refresh}>Retry</button>
        </div>
      )}
      {draft && arranging && (
        <div className="st-notice st-arrange-bar">
          <span>Drag sections to reorder your dashboard.</span>
          <button
            className="st-button st-small"
            onClick={() => {
              setDraft(null);
              setArranging(false);
            }}
          >
            Cancel
          </button>
          <button
            className="st-button st-primary st-small"
            onClick={() => {
              persist(draft);
              setDraft(null);
              setArranging(false);
            }}
          >
            <FiCheck />
            Save layout
          </button>
        </div>
      )}
      <div className="st-dashboard-widgets">
        {!selectedLayout.order.some(
          (id) => !selectedLayout.hidden.includes(id) && allowedWidget(id),
        ) && (
          <section className="st-card st-empty">
            <h2>No dashboard widgets selected</h2>
            <p>
              Use an enabled module in the navigation, or customize the widgets
              available to your role.
            </p>
            <Link className="st-button" href="/app/support">
              Support
            </Link>
          </section>
        )}
        {selectedLayout.order
          .filter(
            (id) => !selectedLayout.hidden.includes(id) && allowedWidget(id),
          )
          .map((id) => {
            const definition = WIDGETS.find((widget) => widget[0] === id);
            if (!definition) return null;
            return (
              <section
                key={id}
                data-widget={id}
                data-accent={definition[3]}
                draggable={arranging}
                className={arranging ? "st-widget is-arranging" : "st-widget"}
                onDragStart={() => setDrag(id)}
                onDragOver={(event) => {
                  if (arranging) event.preventDefault();
                }}
                onDrop={(event) => {
                  event.preventDefault();
                  if (!draft || !drag || drag === id) return;
                  const order = draft.order.filter((item) => item !== drag);
                  order.splice(order.indexOf(id), 0, drag);
                  setDraft({ ...draft, order });
                  setDrag(null);
                }}
              >
                <h2 className="st-section-title">
                  <Icon name={definition[2]} size={16} />
                  {definition[1]}
                </h2>
                {widgets[id]}
              </section>
            );
          })}
      </div>
      {draft && !arranging && (
        <Modal title="Customize dashboard" className="st-customize" onClose={() => setDraft(null)}>
            <header>
              <h2>Customize dashboard</h2>
              <button
                className="st-icon-button"
                aria-label="Close customization"
                autoFocus
                onClick={() => setDraft(null)}
              >
                <FiX />
              </button>
            </header>
            <div className="st-dialog-body">
              <fieldset className="st-sidebar-colour-options">
                <legend>Sidebar colour</legend>
                {(["blue", "white"] as const).map((colour) => <label key={colour} className={draftSidebar === colour ? "is-selected" : ""}>
                  <input type="radio" name="sidebar-colour" value={colour} checked={draftSidebar === colour} onChange={() => setDraftSidebar(colour)} />
                  <span className={`st-sidebar-swatch is-${colour}`} aria-hidden="true" />
                  {colour === "blue" ? "Blue" : "White"}
                </label>)}
              </fieldset>
              {draft.order.filter(allowedWidget).map((id, index) => (
                <div key={id} className="st-customize-row">
                  <label>
                    <input
                      type="checkbox"
                      checked={!draft.hidden.includes(id)}
                      onChange={(event) =>
                        setDraft({
                          ...draft,
                          hidden: event.target.checked
                            ? draft.hidden.filter((item) => item !== id)
                            : [...draft.hidden, id],
                        })
                      }
                    />
                    {WIDGETS.find((widget) => widget[0] === id)?.[1]}
                  </label>
                  <button
                    className="st-icon-button"
                    aria-label={`Move ${id} up`}
                    disabled={index === 0}
                    onClick={() => reorder(id, -1)}
                  >
                    <FiArrowUp />
                  </button>
                  <button
                    className="st-icon-button"
                    aria-label={`Move ${id} down`}
                    disabled={
                      index === draft.order.filter(allowedWidget).length - 1
                    }
                    onClick={() => reorder(id, 1)}
                  >
                    <FiArrowDown />
                  </button>
                </div>
              ))}
            </div>
            <footer>
              <button
                className="st-button"
                style={{ marginRight: "auto" }}
                onClick={() => { setDraft(DEFAULT); setDraftSidebar("white"); }}
              >
                Reset
              </button>
              <button className="st-button" onClick={() => setDraft(null)}>
                Cancel
              </button>
              <button
                className="st-button st-primary"
                onClick={() => {
                  persist(draft);
                  setSidebarColour(draftSidebar);
                  setDraft(null);
                }}
              >
                Save changes
              </button>
            </footer>
        </Modal>
      )}
    </>
  );
}
