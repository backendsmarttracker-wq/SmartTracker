"use client";
import { useCallback, useMemo, useState } from "react";
import DataTable, { type Column } from "./DataTable";
import FleetKpis from "./FleetKpis";
import PageHeader from "./PageHeader";
import ConfirmDialog from "./ConfirmDialog";
import AccountPicker from "./AccountPicker";
import FilterMenu from "./FilterMenu";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import { pageById } from "./navigation";
import { type DataRow } from "./data";
import { geoRequest } from "./geo";
import DeviceCreateDialog from "./DeviceCreateDialog";
import GatewayConnectionPanel from "./GatewayConnectionPanel";
import Modal from "./Modal";
import ReplaceTrackerDialog from "./ReplaceTrackerDialog";
import AccountLinksDialog from "./AccountLinksDialog";
import { FiPlus, FiX } from "react-icons/fi";
const EMPTY_FILTERS = { status: "", deviceType: "", carrier: "", hasSim: "", accountId: "" };
export default function FleetRegister({ mode, columns }: { mode: "devices" | "vehicles"; columns: Column[] }) {
  const { account } = useWorkspace(); const [filters, setFilters] = useState(EMPTY_FILTERS), [draft, setDraft] = useState(EMPTY_FILTERS), [revision, setRevision] = useState(0);
  const [replacing, setReplacing] = useState<DataRow | null>(null);
  const [bulk, setBulk] = useState<{ rows: DataRow[]; action: "archive" | "assign" } | null>(null), [destination, setDestination] = useState(""), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const [search, setSearch] = useState(""); const onQuery = useCallback(({ search }: { search: string; sort: string }) => setSearch(search), []);
  const [creating, setCreating] = useState(false);
  const [intake,setIntake]=useState<DataRow|null>(null);
  const [linking,setLinking]=useState<DataRow|null>(null);
  const query = useMemo(() => { const params = new URLSearchParams({ kind: mode === "vehicles" ? "vehicles" : "all" }); Object.entries(filters).forEach(([key, value]) => { if (value) params.set(key, value); }); return params.toString(); }, [filters, mode]);
  const summaryQuery = new URLSearchParams(query); summaryQuery.delete("status"); if (search) summaryQuery.set("search", search);
  const manager = canManageDevices(account), administrator = manager && account.roles.some((role) => ["SUPER_ADMIN", "ADMIN", "TENANT_ADMIN"].includes(role));
  async function confirm() {
    if (!bulk || busy) return; setBusy(true); setError("");
    try { await geoRequest("/api/devices/bulk", "POST", { ids: bulk.rows.map((row) => row.id), action: bulk.action, organisationId: bulk.action === "assign" ? destination : null }); setBulk(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <><PageHeader page={pageById(mode)!} onRefresh={() => setRevision((value) => value + 1)} actions={manager ? <button className="st-button st-primary" onClick={() => setCreating(true)}><FiPlus />{mode === "vehicles" ? "Add vehicle" : "Add device"}</button> : undefined} />
    {creating && <DeviceCreateDialog vehicle={mode === "vehicles"} onClose={() => setCreating(false)} onSaved={() => { setCreating(false); setRevision(value => value + 1); }} />}
    {linking && <AccountLinksDialog row={linking} onClose={() => setLinking(null)} onSaved={() => setRevision((value) => value + 1)} />}
    <ReplaceTrackerDialog row={replacing} onClose={() => setReplacing(null)} onSaved={() => { setReplacing(null); setRevision((value) => value + 1); }} />
    {intake&&<Modal title="Tracking intake" className="st-intake-dialog" onClose={()=>setIntake(null)}><header><div><h2>Tracking intake</h2><p className="m-0 text-xs text-[var(--st-muted)]">{String(intake.vehiclePlate||intake.name||intake.imei||"")}</p></div><button type="button" className="st-icon-button" aria-label="Close tracking intake" onClick={()=>setIntake(null)}><FiX /></button></header><div className="st-dialog-body"><GatewayConnectionPanel deviceId={String(intake.id)} canEdit={manager} onSaved={()=>setRevision(value=>value+1)}/></div><footer><button type="button" className="st-button" onClick={()=>setIntake(null)}>Close</button></footer></Modal>}
    <FleetKpis key={revision} mode={mode} endpoint={`/api/devices/summary?${summaryQuery}`} active={filters.status} onFilter={(status) => setFilters({ ...filters, status: filters.status === status ? "" : status })} />
    <DataTable id={`${mode}-register`} endpoint={`/api/devices/filter?${query}`} columns={columns} serverPaged deviceRows importEndpoint="/api/devices/import" refreshKey={revision} rowActions={row=>manager&&String(row.deviceType).toLowerCase()!=="fuel sensor"?[{label:"Account links",onClick:()=>setLinking(row)},{label:"Tracking intake",onClick:()=>setIntake(row)},{label:"Replace tracker",onClick:()=>setReplacing(row)}]:[]} onQueryChange={onQuery} filters={<FilterMenu title={mode === "vehicles" ? "Vehicle filters" : "Device filters"} count={Object.values(filters).filter(Boolean).length} onOpen={() => setDraft(filters)} onApply={() => setFilters({ ...draft, deviceType: draft.deviceType.trim(), carrier: draft.carrier.trim() })} onClear={() => { setFilters(EMPTY_FILTERS); setDraft(EMPTY_FILTERS); }}>
      <label>Status<select value={draft.status} onChange={(event) => setDraft({ ...draft, status: event.target.value })}><option value="">All statuses</option>{(mode === "vehicles" ? ["moving", "idle", "stopped", "inactive"] : ["online", "offline", "never"]).map((value) => <option key={value} value={value}>{value === "never" ? "Never reported" : value.charAt(0).toUpperCase() + value.slice(1)}</option>)}</select></label>
      <label>Device type<input value={draft.deviceType} maxLength={80} placeholder="Any device type" onChange={(event) => setDraft({ ...draft, deviceType: event.target.value })} /></label>
      <label>Carrier<input value={draft.carrier} maxLength={80} placeholder="Any carrier" onChange={(event) => setDraft({ ...draft, carrier: event.target.value })} /></label>
      <label>SIM<select value={draft.hasSim} onChange={(event) => setDraft({ ...draft, hasSim: event.target.value })}><option value="">Any SIM status</option><option value="true">Has SIM</option><option value="false">No SIM</option></select></label>
      <div data-wide><span>Account</span><AccountPicker label="Filter account" endpoint="/api/accounts" value={draft.accountId} onChange={(accountId) => setDraft({ ...draft, accountId })} emptyLabel="All selected accounts" /></div>
    </FilterMenu>} bulkActions={(rows) => manager ? <>{administrator && <button className="st-button st-small" onClick={() => { setError(""); setDestination(""); setBulk({ rows, action: "assign" }); }}>Assign account</button>}<button className="st-button st-small" onClick={() => { setError(""); setBulk({ rows, action: "archive" }); }}>Archive selected</button></> : null} />
    <ConfirmDialog open={!!bulk} title={bulk?.action === "assign" ? "Assign account" : "Archive vehicles"} message={bulk?.action === "assign" ? `Transfer ownership of ${bulk.rows.length} selected vehicles? Each one uses a free seat of the same plan in the destination account. To share without moving, use Account links in the row menu.` : `Archive ${bulk?.rows.length ?? 0} selected devices? Their recorded history is kept.`} confirmLabel={bulk?.action === "assign" ? "Assign account" : "Archive selected"} busy={busy} error={error} onConfirm={() => void confirm()} onClose={() => { if (!busy) setBulk(null); }}>
      {bulk?.action === "assign" && <AccountPicker endpoint="/api/accounts" label="Destination account" emptyLabel="Choose the destination account…" value={destination} onChange={setDestination} required disabled={busy} />}
    </ConfirmDialog>
  </>;
}
