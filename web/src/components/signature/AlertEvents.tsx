"use client";
import Link from "next/link";
import { createElement, useCallback, useEffect, useMemo, useState } from "react";
import { FiChevronDown, FiFilter } from "react-icons/fi";
import DataTable, { type Column } from "./DataTable";
import PageHeader from "./PageHeader";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { geoRequest } from "./geo";
import { type DataRow } from "./data";
import DevicePicker from "./DevicePicker";
import styles from "./AlertEvents.module.css";
import { alertLabel, severityLabel } from "@/lib/alertLabel";
import { alertIcon } from "@/lib/alertIcon";
import { announceAlertsChanged } from "@/app/app/AlertWatcher";
const ALERT_TYPES = ["OVERSPEED", "HARSH_BRAKE", "HARSH_ACCEL", "HARSH_CORNERING", "CRASH", "IMPACT", "GEOFENCE_ENTER", "GEOFENCE_EXIT", "IDLE_EXCEEDED", "IGNITION_ON", "IGNITION_OFF", "IGNITION_ANOMALY", "UNEXPECTED_MOVEMENT", "VIBRATION_SHOCK", "SOS", "DOOR_OPEN", "POWER_CUT", "LOW_EXTERNAL_BATTERY", "LOW_INTERNAL_BATTERY", "GPS_SIGNAL_LOSS", "LOW_GPS_SIGNAL", "DASHCAM_ALERT", "ANTENNA_CUT", "SERVICE_DUE", "TEMPERATURE_ALERT", "WEIGHT_LOAD_CHANGE", "DEVICE_OFFLINE", "LOW_FUEL", "FUEL_DRAINAGE", "POI_ENTER", "POI_EXIT", "DEVICE_TAMPER", "TOWING", "GPS_JAMMING", "POWER_RESTORED", "LICENCE_EXPIRY", "LICENCE_RENEWAL_FAILED"];
/** ISO instants (e.g. the Today card's local midnight) shown in the browser's own time in datetime-local inputs. */
function localInput(value: string) {
  if (!value || !/[zZ]|[+-]\d\d:?\d\d$/.test(value)) return value;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "" : new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}
type Summary = { total: number; today: number; unacknowledged: number; critical: number; types: Record<string, number> };
const columns: Column[] = [{ key: "vehicle", label: "Vehicle" }, { key: "alertTime", label: "Time", render: (row) => new Date(String(row.alertTime)).toLocaleString() }, { key: "alertType", label: "Type", render: (row) => <span className={styles.type}>{createElement(alertIcon(row.alertType), { "aria-hidden": true })}{alertLabel(row.alertType)}</span> }, { key: "severity", label: "Severity", render: (row) => <span className={styles.severity} data-level={row.severity}>{severityLabel(row.severity)}</span> }, { key: "message", label: "Message", sortable: false }, { key: "acknowledged", label: "Status", render: (row) => row.acknowledged ? "Acknowledged" : "Unacknowledged" }];
export default function AlertEvents({ onSettings, admin = false }: { onSettings?: () => void; admin?: boolean }) {
  const endpoint = admin ? "/api/admin/alert-feed" : "/api/alert-feed";
  const { scope } = useWorkspace(); const [filters, setFilters] = useState({ from: "", to: "", type: "", severity: "", deviceId: "", acknowledged: "" });
  const [search, setSearch] = useState(""), [summary, setSummary] = useState<Summary | null>(null), [revision, setRevision] = useState(0), [error, setError] = useState(""), [busy, setBusy] = useState(false);
  const query = useMemo(() => { const params = new URLSearchParams(); for (const [key, value] of Object.entries(filters)) if (value) params.set(key, ["from", "to"].includes(key) ? new Date(value).toISOString() : value); scope?.forEach((id) => params.append("organisationId", id)); return params.toString(); }, [filters, scope]);
  const [filtersOpen, setFiltersOpen] = useState(false), filterCount = Object.values(filters).filter(Boolean).length;
  const onQuery = useCallback(({ search }: { search: string; sort: string }) => setSearch(search), []);
  useEffect(() => {
    const controller = new AbortController(), timer = setTimeout(() => {
      if (scope?.length === 0) { setSummary({ total: 0, today: 0, unacknowledged: 0, critical: 0, types: {} }); return; }
      void fetch(`${endpoint}/summary?${query}&search=${encodeURIComponent(search)}&timeZone=${encodeURIComponent(Intl.DateTimeFormat().resolvedOptions().timeZone)}`, { signal: controller.signal }).then(async (response) => { if (!response.ok) throw new Error("Alert summary unavailable."); setSummary(await response.json()); }).catch((failure) => { if (!controller.signal.aborted) setError(failure.message); });
    }, 200); return () => { controller.abort(); clearTimeout(timer); };
  }, [query, search, revision, scope, endpoint]);
  async function acknowledge(rows: DataRow[], clear?: () => void) {
    if (busy) return; setBusy(true); setError("");
    try { await geoRequest(`${endpoint}/acknowledge-bulk`, "POST", { ids: rows.filter((row) => !row.acknowledged).map((row) => row.id), organisationId: scope }); clear?.(); setRevision((value) => value + 1); announceAlertsChanged(); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  /** Every unread alert matching the current filters, in one request. */
  async function acknowledgeAll() {
    if (busy) return; setBusy(true); setError("");
    const body: Record<string, unknown> = { organisationId: scope, search: search || null };
    for (const key of ["type", "severity", "deviceId"] as const) if (filters[key]) body[key] = filters[key];
    for (const key of ["from", "to"] as const) if (filters[key]) body[key] = new Date(filters[key]).toISOString();
    try { await geoRequest(`${endpoint}/acknowledge-all`, "POST", body); setRevision((value) => value + 1); announceAlertsChanged(); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function exportFiltered() {
    setError("");
    try {
      const response = await fetch(`${endpoint}/export?${query}&search=${encodeURIComponent(search)}`);
      if (!response.ok) throw new Error("The filtered alerts could not be exported.");
      const link = document.createElement("a"); link.href = URL.createObjectURL(await response.blob()); link.download = "alerts.csv"; link.click(); URL.revokeObjectURL(link.href);
    } catch (failure) { setError((failure as Error).message); }
  }
  const alertTypes = useMemo(() => Array.from(new Set([...ALERT_TYPES, ...Object.keys(summary?.types ?? {})])).sort((a, b) => alertLabel(a).localeCompare(alertLabel(b))), [summary]);
  const cards = [{ key: "total", label: "All alerts", value: summary?.total, accent: "blue", active: !Object.values(filters).some(Boolean), click: () => setFilters({ from: "", to: "", type: "", severity: "", deviceId: "", acknowledged: "" }) },
    { key: "today", label: "Today", value: summary?.today, accent: "green", active: !!filters.from, click: () => { const midnight = new Date(); midnight.setHours(0, 0, 0, 0); setFilters((old) => ({ ...old, from: old.from ? "" : midnight.toISOString(), to: "" })); } },
    { key: "unacknowledged", label: "Unacknowledged", value: summary?.unacknowledged, accent: "amber", active: filters.acknowledged === "false", click: () => setFilters((old) => ({ ...old, acknowledged: old.acknowledged === "false" ? "" : "false" })) },
    { key: "critical", label: "Critical", value: summary?.critical, accent: "red", active: filters.severity === "HIGH,CRITICAL", click: () => setFilters((old) => ({ ...old, severity: old.severity === "HIGH,CRITICAL" ? "" : "HIGH,CRITICAL" })) },
    // The two most frequent types keep the strip on one row; every type stays available in the Type filter.
    ...Object.entries(summary?.types ?? {}).sort((a, b) => b[1] - a[1]).slice(0, 2).map(([type, value]) => ({ key: type, label: alertLabel(type), value, accent: "violet", active: filters.type === type, click: () => setFilters((old) => ({ ...old, type: old.type === type ? "" : type })) }))];
  return <div className={styles.page}><PageHeader page={pageById("alerts")!} actions={onSettings ? <><button className="st-button" disabled={busy || !summary?.unacknowledged} onClick={() => void acknowledgeAll()}>Acknowledge all</button><Link className="st-button" href="/app/control/alert-rules">Configure alerts</Link><button className="st-button" onClick={onSettings}>My notification preferences</button></> : undefined} />
    {error && <p className="st-error" role="alert">{error}</p>}
    <section className="st-kpi-strip" style={{ "--kpi-count": cards.length } as React.CSSProperties}>{cards.map((card) => <button className="st-kpi-card" key={card.key} data-accent={card.accent} aria-pressed={card.active} onClick={card.click}><span className="st-kpi-card-text"><small>{card.label}</small><strong>{card.value?.toLocaleString() ?? "—"}</strong></span></button>)}</section>
    <button type="button" className={`st-button ${styles.toggle}`} aria-expanded={filtersOpen} aria-controls="st-alert-filters" onClick={() => setFiltersOpen(!filtersOpen)}><FiFilter aria-hidden="true" />Filters{filterCount > 0 && <span>{filterCount}</span>}<FiChevronDown aria-hidden="true" /></button>
    <section id="st-alert-filters" className={styles.filters} data-open={filtersOpen || undefined} aria-label="Alert filters">
      {(["from", "to"] as const).map((key) => <label key={key}>{key === "from" ? "From" : "To"}<input type="datetime-local" value={localInput(filters[key])} onChange={(event) => setFilters({ ...filters, [key]: event.target.value })} /></label>)}
      <label>Type<select value={filters.type} onChange={(event) => setFilters({ ...filters, type: event.target.value })}><option value="">All types</option>{alertTypes.map((type) => <option key={type} value={type}>{alertLabel(type)}</option>)}</select></label>
      <label>Severity<select value={filters.severity} onChange={(event) => setFilters({ ...filters, severity: event.target.value })}><option value="">All severities</option><option value="HIGH,CRITICAL">Critical &amp; high</option><option value="CRITICAL">Critical</option><option value="HIGH">High</option><option value="MEDIUM">Medium</option><option value="LOW">Low</option></select></label>
      <div><label>Vehicle</label><DevicePicker value={filters.deviceId} onChange={(deviceId) => setFilters({ ...filters, deviceId })} kind="vehicles" /></div>
      <label>Status<select value={filters.acknowledged} onChange={(event) => setFilters({ ...filters, acknowledged: event.target.value })}><option value="">All alerts</option><option value="false">Unacknowledged</option><option value="true">Acknowledged</option></select></label>
    </section>
    <DataTable key={query} id="alert-events" endpoint={`${endpoint}/page?${query}`} columns={columns} serverPaged refreshKey={revision} onQueryChange={onQuery} onExport={exportFiltered} bulkActions={(rows, clear) => <button className="st-button st-small" disabled={busy || rows.every((row) => row.acknowledged)} onClick={() => void acknowledge(rows, clear)}>Acknowledge selected</button>} rowActions={(row) => [{ label: row.acknowledged ? "Acknowledged" : "Acknowledge", disabled: busy || !!row.acknowledged, onClick: () => void acknowledge([row]) }, { label: "Show vehicle", href: `${admin ? "/admin/map" : "/app/map"}?vehicle=${encodeURIComponent(String(row.deviceId))}` }]} />
  </div>;
}
