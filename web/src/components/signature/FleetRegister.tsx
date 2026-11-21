"use client";
import { useCallback, useMemo, useState } from "react";
import DataTable, { type Column } from "./DataTable";
import FleetKpis from "./FleetKpis";
import PageHeader from "./PageHeader";
import ConfirmDialog from "./ConfirmDialog";
import AccountPicker from "./AccountPicker";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import { pageById } from "./navigation";
import { type DataRow } from "./data";
import { geoRequest } from "./geo";
import styles from "./FleetRegister.module.css";
export default function FleetRegister({ mode, columns }: { mode: "devices" | "vehicles"; columns: Column[] }) {
  const { account } = useWorkspace(); const [filters, setFilters] = useState({ status: "", deviceType: "", carrier: "", hasSim: "", accountId: "" }), [revision, setRevision] = useState(0);
  const [bulk, setBulk] = useState<{ rows: DataRow[]; action: "archive" | "assign" } | null>(null), [destination, setDestination] = useState(""), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const [search, setSearch] = useState(""); const onQuery = useCallback(({ search }: { search: string; sort: string }) => setSearch(search), []);
  const query = useMemo(() => { const params = new URLSearchParams({ kind: mode === "vehicles" ? "vehicles" : "all" }); Object.entries(filters).forEach(([key, value]) => { if (value) params.set(key, value); }); return params.toString(); }, [filters, mode]);
  const summaryQuery = new URLSearchParams(query); summaryQuery.delete("status"); if (search) summaryQuery.set("search", search);
  const manager = canManageDevices(account), administrator = manager && account.roles.some((role) => ["SUPER_ADMIN", "ADMIN", "TENANT_ADMIN"].includes(role));
  async function confirm() {
    if (!bulk || busy) return; setBusy(true); setError("");
    try { await geoRequest("/api/devices/bulk", "POST", { ids: bulk.rows.map((row) => row.id), action: bulk.action, organisationId: bulk.action === "assign" ? destination : null }); setBulk(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <><PageHeader page={pageById(mode)!} onRefresh={() => setRevision((value) => value + 1)} />
    <FleetKpis key={revision} mode={mode} endpoint={`/api/devices/summary?${summaryQuery}`} active={filters.status} onFilter={(status) => setFilters({ ...filters, status: filters.status === status ? "" : status })} />
    <details className={styles.filters}><summary className="st-button">Filters{Object.values(filters).filter(Boolean).length ? ` (${Object.values(filters).filter(Boolean).length})` : ""}</summary><div className={styles.grid}>
      <label>Status<select value={filters.status} onChange={(event) => setFilters({ ...filters, status: event.target.value })}><option value="">All statuses</option>{(mode === "vehicles" ? ["moving", "idle", "stopped", "inactive"] : ["online", "offline", "never"]).map((value) => <option key={value} value={value}>{value === "never" ? "Never reported" : value}</option>)}</select></label>
      <label>Device type<input value={filters.deviceType} placeholder="e.g. GPS Tracker" onChange={(event) => setFilters({ ...filters, deviceType: event.target.value })} /></label>
      <label>Carrier<input value={filters.carrier} placeholder="e.g. MTN" onChange={(event) => setFilters({ ...filters, carrier: event.target.value })} /></label>
      <label>SIM<select value={filters.hasSim} onChange={(event) => setFilters({ ...filters, hasSim: event.target.value })}><option value="">Any SIM status</option><option value="true">Has SIM</option><option value="false">No SIM</option></select></label>
      <div><label>Account</label><AccountPicker endpoint="/api/accounts" value={filters.accountId} onChange={(accountId) => setFilters({ ...filters, accountId })} emptyLabel="All selected accounts" /></div>
      <button className="st-button" onClick={() => setFilters({ status: "", deviceType: "", carrier: "", hasSim: "", accountId: "" })}>Clear filters</button>
    </div></details>
    <DataTable key={query} id={`${mode}-register`} endpoint={`/api/devices/filter?${query}`} columns={columns} serverPaged deviceRows importEndpoint="/api/devices/import" refreshKey={revision} onQueryChange={onQuery} bulkActions={(rows) => manager ? <>{administrator && <button className="st-button st-small" onClick={() => { setError(""); setDestination(""); setBulk({ rows, action: "assign" }); }}>Assign account</button>}<button className="st-button st-small" onClick={() => { setError(""); setBulk({ rows, action: "archive" }); }}>Archive selected</button></> : null} />
    <ConfirmDialog open={!!bulk} title={bulk?.action === "assign" ? "Assign account" : "Archive vehicles"} message={bulk?.action === "assign" ? `Move ${bulk.rows.length} selected devices to another account? Existing account data boundaries and licence rules apply.` : `Archive ${bulk?.rows.length ?? 0} selected devices? Their recorded history is kept.`} confirmLabel={bulk?.action === "assign" ? "Assign account" : "Archive selected"} busy={busy} error={error} onConfirm={() => void confirm()} onClose={() => { if (!busy) setBulk(null); }}>
      {bulk?.action === "assign" && <AccountPicker endpoint="/api/accounts" value={destination} onChange={setDestination} required disabled={busy} />}
    </ConfirmDialog>
  </>;
}
