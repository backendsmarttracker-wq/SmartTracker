"use client";
import Modal from "./Modal";
import Link from "next/link";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import {
  FiArrowDown,
  FiArrowUp,
  FiArrowUpRight,
  FiCheck,
  FiDownload,
  FiSettings,
  FiX,
} from "react-icons/fi";
import PageHeader from "./PageHeader";
import Icon from "./Icon";
import { pageById } from "./navigation";
import { accentIcon, type Accent } from "./accent";
import { useDashboardData } from "./useDashboardData";
import { useMileageData } from "./useMileageData";
import { useWorkspace } from "./WorkspaceContext";
import { canReadModule, canReadFleetInsights } from "./access";
import {
  read,
  numeric,
  rowsFrom,
  textOf,
  csvDownload,
} from "./data";

const WIDGETS = [
  ["motion", "Fleet motion", "activity", "green"],
  ["fuel", "Fuel snapshot", "fuel", "teal"],
  ["connectivity", "Status charts", "dashboard", "blue"],
  ["drivers", "Driver intelligence", "users", "violet"],
  ["telemetry", "Telemetry", "activity", "blue"],
  ["video", "Video snapshot", "video", "red"],
  ["activity", "Recent activity", "history", "amber"],
  ["mileage", "Mileage by vehicle", "truck", "green"],
] as const;
type Layout = { order: string[]; hidden: string[] };
const DEFAULT: Layout = { order: WIDGETS.map(([id]) => id), hidden: [] };
function Donut({
  label,
  values,
  accent,
}: {
  label: string;
  values: { label: string; value: number; color: string }[];
  accent?: Accent;
}) {
  const total = values.reduce((sum, item) => sum + item.value, 0);
  return (
    <article className="st-card" data-accent={accent}>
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
            <strong>{total}</strong>
            <small>devices</small>
          </span>
        </div>
        <div className="st-chart-legend">
          {values.map((item) => (
            <div key={item.label}>
              <i style={{ background: item.color }} />
              <span>{item.label}</span>
              <strong>{item.value}</strong>
              <small>
                {total ? Math.round((item.value / total) * 100) : 0}%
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
    <div className="st-band">
      {items.map((item) => {
        const body = (
          <>
            {item.action ? (
              <>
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
                <strong>{item.value}</strong>
              </>
            )}
            {item.note && <small>{item.note}</small>}
          </>
        );
        return item.href ? (
          <Link
            href={item.href}
            key={item.label}
            className={item.action ? "st-band-action" : undefined}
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
function Mileage({ revision }: { revision: number }) {
  const { scope } = useWorkspace();
  const [period, setPeriod] = useState("Today"),
    [query, setQuery] = useState(""),
    [from, setFrom] = useState(""),
    [to, setTo] = useState("");
  const dates = useMemo(() => {
    const end = new Date(revision);
    const start = new Date(end);
    start.setHours(0, 0, 0, 0);
    if (period === "7D") start.setDate(start.getDate() - 6);
    if (period === "30D") start.setDate(start.getDate() - 29);
    if (period === "Custom") {
      if (!from || !to) return null;
      return {
        from: new Date(from).toISOString(),
        to: new Date(to).toISOString(),
      };
    }
    return { from: start.toISOString(), to: end.toISOString() };
  }, [period, from, to, revision]);
  const { rows, loading, error, hasMore, loadingMore, loadMore, total } = useMileageData(dates, scope, query);
  const filtered = rows.filter((row) =>
      [row.vehiclePlate, row.name]
        .join(" ")
        .toLowerCase()
        .includes(query.toLowerCase()),
    ),
    max = Math.max(1, ...filtered.map((row) => numeric(row.distanceKm) ?? 0));
  return (
    <div className="st-card">
      {/* One header row: period, search and export (the toolbar no longer stacks under the tabs). */}
      <div className="st-card-head st-mileage-head">
        <div className="st-tabs" aria-label="Mileage period">
          {["Today", "7D", "30D", "Custom"].map((value) => (
            <button
              key={value}
              className={period === value ? "is-active" : ""}
              aria-pressed={period === value}
              onClick={() => setPeriod(value)}
            >
              {value}
            </button>
          ))}
        </div>
        <label className="st-search">
          <Icon name="truck" size={15} />
          <input
            aria-label="Search mileage by vehicle"
            placeholder="Search vehicles"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </label>
        <div className="st-toolbar-right">
          <button
            className="st-button st-small"
            title="Distance covered: odometer where reported, otherwise GPS"
            disabled={loading || !rows.length}
            onClick={() =>
              csvDownload(
                "vehicle-mileage.csv",
                ["Vehicle", "Trips", "Distance (km)"],
                filtered.map((row) => [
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
      {period === "Custom" && (
        <div className="st-card-body st-form-grid">
          <label className="st-field">
            <span>From</span>
            <input
              className="st-input"
              type="datetime-local"
              value={from}
              onChange={(e) => setFrom(e.target.value)}
            />
          </label>
          <label className="st-field">
            <span>To</span>
            <input
              className="st-input"
              type="datetime-local"
              value={to}
              onChange={(e) => setTo(e.target.value)}
            />
          </label>
        </div>
      )}
      <div
        className="st-mileage-scroll"
        tabIndex={0}
        role="region"
        aria-label="Mileage by vehicle; scroll for more rows"
        onScroll={(event) => { const element = event.currentTarget; if (element.scrollTop + element.clientHeight >= element.scrollHeight - 100) loadMore(); }}
      >
        <table className="st-table">
          <thead>
            <tr>
              <th>Vehicle</th>
              <th className="st-number">Trips</th>
              <th className="st-number">Distance</th>
            </tr>
          </thead>
          <tbody>
            {loading ? (
              <tr>
                <td colSpan={3}>Loading mileage…</td>
              </tr>
            ) : error ? (
              <tr>
                <td colSpan={3} role="status">
                  {error}
                </td>
              </tr>
            ) : !filtered.length ? (
              <tr>
                <td colSpan={3}>
                  {period === "Custom" && !dates
                    ? "Choose a date range."
                    : "No mileage recorded for this scope."}
                </td>
              </tr>
            ) : (
              filtered.map((row) => (
                <tr key={String(row.deviceId)}>
                  <td>
                    <Link
                      className="st-link"
                      href={`/app/map?vehicle=${encodeURIComponent(String(row.deviceId))}`}
                    >
                      {textOf(row.vehiclePlate ?? row.name)}
                    </Link>
                    {row.vehiclePlate && String(row.name ?? "").trim().toLowerCase() !== String(row.vehiclePlate).trim().toLowerCase() ? (
                      <small>{textOf(row.name)}</small>
                    ) : null}
                  </td>
                  <td className="st-number">{textOf(row.tripCount)}</td>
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
              ))
            )}
          </tbody>
        </table>
        {hasMore && <button className="st-button st-small st-mileage-more" disabled={loadingMore} onClick={loadMore}>{loadingMore ? "Loading more…" : `Load more vehicles (${rows.length} of ${total})`}</button>}
      </div>
    </div>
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
    [activityPage, setActivityPage] = useState(1),
    [revision, setRevision] = useState(() => Date.now());
  function refresh() {
    fleet.refresh();
    setRevision(Date.now());
  }
  useEffect(() => {
    const timer = setInterval(() => setRevision(Date.now()), 30000);
    return () => clearInterval(timer);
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
  const alerts = snapshot?.recentActivity ?? [];
  const activityIndex = Math.min(
    activityPage,
    Math.max(1, Math.ceil(alerts.length / 6)),
  );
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
            note: "Below 15%",
            href: "/app/fuel-monitoring",
          },
        ]}
      />
    ),
    connectivity: (
      <div className="st-grid st-grid-3">
        <Donut
          label="Device connectivity"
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
          accent="green"
          values={[
            { label: "Moving", value: counts.moving, color: "#159957" },
            { label: "Idle", value: counts.idle, color: "#d28b08" },
            { label: "Stopped", value: counts.stopped, color: "#e5484d" },
            { label: "Inactive", value: counts.inactive, color: "#8b5cf6" },
          ]}
        />
        <article className="st-card" data-accent="violet">
          <div className="st-card-head">
            <h2>Driver directory</h2>
            <Link href="/app/drivers" className="st-link">
              Drivers
            </Link>
          </div>
          <div className="st-card-body">
            <strong className="st-large-figure">
              {snapshot?.drivers.total ?? "—"}
            </strong>
            <p className="st-muted">Registered drivers</p>
            <p className="st-muted">
              Vehicle assignments are managed in the driver directory.
            </p>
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
            label: "Driver performance", accent: "violet",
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
          { label: "Reporting vehicles", value: seenCount, accent: "blue", icon: "truck" },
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
    video: (
      <Band
        items={[
          {
            label: "Registered cameras", accent: "blue", icon: "camera",
            value: snapshot?.cameras ?? "—",
            href: "/app/video/cameras",
          },
          {
            label: "Streaming", accent: "teal",
            value: "View streams",
            href: "/app/cctv",
            action: true,
          },
          {
            label: "Video events", accent: "red",
            value: "Review evidence",
            action: true,
            href: "/app/video/events",
          },
          {
            label: "Driver scores", accent: "violet",
            value: "View scores",
            action: true,
            href: "/app/drivers/performance",
          },
        ]}
      />
    ),
    activity: (
      <div className={`st-grid st-activity-grid${canReadFleetInsights(account) ? " st-grid-2" : ""}`}>
        {canReadFleetInsights(account) && <article className="st-card" data-accent="blue">
          <div className="st-card-head">
            <h2>Fleet insights</h2>
            <Link href="/app/analytics" className="st-link">
              View all
            </Link>
          </div>
          <div className="st-card-body">
            {rowsFrom(fleet.insights?.topInsights)
              .slice(0, 4)
              .map((row) => (
                <div key={String(row.id)} className="st-activity-item">
                  <strong>{textOf(row.title)}</strong>
                  <p className="st-muted">{textOf(row.summary)}</p>
                  <button
                    className="st-button st-small"
                    onClick={() =>
                      window.dispatchEvent(
                        new CustomEvent("fleet-ai:ask", {
                          detail: {
                            question: `Explain this fleet insight: ${textOf(row.title)}`,
                          },
                        }),
                      )
                    }
                  >
                    Ask AI Assistant
                  </button>
                </div>
              ))}
            {!rowsFrom(fleet.insights?.topInsights).length && (
              <p className="st-muted">{fleet.insightsUnavailable ? "Fleet insights are temporarily unavailable." : fleet.loading ? "Loading fleet insights…" : "No active fleet insights."}</p>
            )}
          </div>
        </article>}
        <article className="st-card" data-accent="red">
          <div className="st-card-head">
            <h2>Recent activity</h2>
            <Link href="/app/alerts" className="st-link">
              View alerts
            </Link>
          </div>
          <div className="st-card-body">
            {alerts
              .slice((activityIndex - 1) * 6, activityIndex * 6)
              .map((row) => (
                <div className="st-activity-row" key={String(row.id)}>
                  <span>
                    {textOf(read(row, "message", "type", "alertType"))}
                  </span>
                  <time>
                    {new Date(
                      textOf(
                        read(row, "alertTime", "eventTime", "createdAt"),
                        "",
                      ),
                    ).toLocaleTimeString([], {
                      hour: "2-digit",
                      minute: "2-digit",
                    })}
                  </time>
                </div>
              ))}
            {!alerts.length && <p className="st-muted">No recent alerts.</p>}
          </div>
          <div className="st-table-footer">
            <span>{alerts.length} alerts</span>
            <div className="st-pagination">
              <button
                aria-label="Previous activity"
                disabled={activityIndex <= 1}
                onClick={() => setActivityPage((value) => value - 1)}
              >
                ‹
              </button>
              <button
                aria-label="Next activity"
                disabled={activityIndex * 6 >= alerts.length}
                onClick={() => setActivityPage((value) => value + 1)}
              >
                ›
              </button>
            </div>
          </div>
        </article>
      </div>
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
