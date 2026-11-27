"use client";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { FiPlus, FiX } from "react-icons/fi";
import PageHeader from "./PageHeader";
import AccountPicker from "./AccountPicker";
import DataTable, { type Column } from "./DataTable";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { rowsFrom, textOf, type DataRow } from "./data";
import Icon from "./Icon";
import { clearScopedReads } from "@/lib/scopedReadCache";
import LicenceLifecycleSettings from "./LicenceLifecycleSettings";

type Plan = { code: string; name: string; modules: string[] };
type Kind = "issue" | "delegate" | "assign" | "renew" | "release" | "revoke";
type Action = { kind: Kind; row?: DataRow };
const number = (row: DataRow, key: string) => Number(row[key] ?? 0).toLocaleString();
const date = (value: unknown) => value ? new Date(String(value)).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" }) : "—";
const inventoryColumns: Column[] = [
  { key: "organisationName", label: "Account" },
  { key: "planName", label: "Plan" },
  { key: "durationDays", label: "Term (days)", numeric: true },
  { key: "quantity", label: "Seats held", numeric: true, render: (row) => number(row, "quantity") },
  { key: "available", label: "Available", numeric: true, render: (row) => number(row, "available") },
  { key: "inUse", label: "Active", numeric: true, render: (row) => number(row, "inUse") },
  { key: "exhausted", label: "Spent", numeric: true, sortable: false, render: (row) => number(row, "exhausted") },
  { key: "expired", label: "Expired", numeric: true, render: (row) => number(row, "expired") },
  { key: "revoked", label: "Status", render: (row) => <span className={`st-status st-status-${row.revoked ? "stopped" : "moving"}`}>{row.revoked ? "Revoked" : Number(row.available) > 0 ? "Available" : Number(row.inUse) > 0 ? "In use" : Number(row.expired) > 0 ? "Expired" : Number(row.exhausted) > 0 ? "Spent" : "Empty"}</span> },
  { key: "createdAt", label: "Created", render: (row) => date(row.createdAt) },
];
const consumptionColumns: Column[] = [
  { key: "vehicle", label: "Vehicle", render: (row) => <Link className="st-link" href={`/app/devices?vehicle=${encodeURIComponent(String(row.deviceId))}`}>{textOf(row.vehicle)}</Link> },
  { key: "organisationName", label: "Account" },
  { key: "planName", label: "Plan" },
  { key: "expiresAt", label: "Expires", render: (row) => date(row.expiresAt) },
  { key: "accessUntil", label: "Grace until", render: (row) => row.status === "Grace" ? date(row.accessUntil) : "—" },
  { key: "remainingSeconds", label: "Days remaining", numeric: true, render: (row) => Math.ceil(Number(row.remainingSeconds ?? 0) / 86400).toLocaleString() },
  { key: "status", label: "Status", render: (row) => <span className={`st-status st-status-${row.status === "Active" ? "moving" : row.status === "Grace" ? "idle" : "stopped"}`}>{textOf(row.status)}</span> },
];
const reconciliationColumns: Column[] = [
  { key: "organisationName", label: "Issued to", sortable: false },
  { key: "planName", label: "Plan", sortable: false },
  { key: "issued", label: "Issued", numeric: true, sortable: false, render: (row) => row.issued == null ? "—" : number(row, "issued") },
  { key: "held", label: "Seats accounted for", numeric: true, sortable: false, render: (row) => number(row, "held") },
  { key: "active", label: "Active", numeric: true, sortable: false, render: (row) => number(row, "active") },
  { key: "available", label: "Available", numeric: true, sortable: false, render: (row) => number(row, "available") },
  { key: "invalid", label: "Invalid records", numeric: true, sortable: false, render: (row) => number(row, "invalid") },
  { key: "status", label: "Check", sortable: false, render: (row) => <span className={`st-status st-status-${row.status === "Balanced" ? "moving" : row.status === "Audit unavailable" ? "idle" : "stopped"}`}>{textOf(row.status)}</span> },
];
const labels: Record<Kind, string> = { issue: "Create licence pack", delegate: "Delegate seats", assign: "Assign to device", renew: "Renew device licence", release: "Release device seat", revoke: "Revoke licence pack" };

export default function LicenceWorkspace({ mode = "inventory" }: { mode?: "inventory" | "consumption" | "catalogue" }) {
  const { admin } = useWorkspace();
  const apiPrefix = admin ? "/api/admin/licences" : "/api/licences";
  const accountEndpoint = admin ? "/api/admin/accounts" : "/api/accounts";
  const [access, setAccess] = useState<{ canIssue: boolean; canDistributeGlobally: boolean; distributableAccountIds: string[] } | null>(null);
  useEffect(() => { const controller = new AbortController(); fetch(`${apiPrefix}/access`, { cache: "no-store", signal: controller.signal }).then(async (response) => { if (!response.ok) throw Error(); return response.json(); }).then((value) => { if (!controller.signal.aborted) setAccess(value); }).catch(() => { if (!controller.signal.aborted) setAccess(null); }); return () => controller.abort(); }, [apiPrefix]);
  const canDistribute = (id: unknown) => Boolean(access && (access.canDistributeGlobally || access.distributableAccountIds.includes(String(id))));
  const [accountId, setAccountId] = useState(""), [accountName, setAccountName] = useState("");
  const accountFilter = useRef<HTMLDetailsElement>(null);
  const [plans, setPlans] = useState<Plan[]>([]), [catalogueError, setCatalogueError] = useState("");
  const [revision, setRevision] = useState(0), [action, setAction] = useState<Action | null>(null), [notice, setNotice] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    fetch(`${apiPrefix}/catalogue`, { cache: "no-store", signal: controller.signal }).then(async (response) => {
      if (!response.ok) throw Error("Licence plans could not be loaded.");
      const value = await response.json();
      if (!Array.isArray(value) || value.length !== 3) throw Error("The licence catalogue is unavailable.");
      if (!controller.signal.aborted) { setPlans(value); setCatalogueError(""); }
    }).catch((cause) => { if (!controller.signal.aborted) setCatalogueError(cause.message); });
    return () => controller.abort();
  }, [revision, apiPrefix]);
  const page = pageById(admin ? (mode === "consumption" ? "licence-consumption" : mode === "catalogue" ? "licence-catalogue" : "licences") : (mode === "consumption" ? "tenant-licence-consumption" : mode === "catalogue" ? "tenant-licence-catalogue" : "tenant-licences"))!;
  const endpoint = `${apiPrefix}${mode === "consumption" ? "/consumption" : ""}${accountId ? "?organisationId=" + encodeURIComponent(accountId) : ""}`;
  return <>
    <PageHeader page={page} tenant={false} onRefresh={() => setRevision((value) => value + 1)} actions={mode === "inventory" && access?.canIssue ? <button className="st-button st-primary" disabled={!plans.length} onClick={() => setAction({ kind: "issue" })}><FiPlus />Create pack</button> : undefined} />
    {catalogueError && <p className="st-error" role="alert">{catalogueError} <button className="st-button st-small" onClick={() => setRevision((value) => value + 1)}>Retry</button></p>}
    {notice && <p className="st-licence-notice" role="status">{notice}</p>}
    {mode === "catalogue" ? <><div className="st-grid st-grid-3">{plans.map((plan) => <article className="st-card" key={plan.code}>
      <div className="st-card-head"><h2>{plan.name}</h2><Icon name="key" /></div>
      <div className="st-card-body"><ul className="st-licence-features">{plan.modules.map((module) => <li key={module}><Icon name="check" size={16} />{({ control: "Live tracking", history: "Trips and replay", reports: "Reports", maintenance: "Maintenance", ai: "AI Assistant", fuel: "Fuel monitoring & CAN diagnostics", video: "Video telematics" } as Record<string, string>)[module] ?? module}</li>)}</ul>{plan.modules.includes("fuel") && <p className="st-muted">Fuel inputs use the linked tracker’s entitlement. CAN requires a compatible tracker, vehicle connection and adapter where needed. A licence does not supply missing hardware readings.</p>}</div>
    </article>)}</div>{access?.canIssue && <section className="st-card" style={{ marginTop: 16 }} aria-labelledby="inventory-checks-title">
      <div className="st-card-head"><h2 id="inventory-checks-title">Inventory checks</h2></div>
      <div className="st-card-body"><p className="st-muted">Issued seats are checked against delegation, current stock and device ownership. Findings do not change inventory.</p></div>
      <DataTable id="licence-reconciliation" endpoint={`${apiPrefix}/reconciliation`} serverPaged scoped={false} columns={reconciliationColumns} refreshKey={revision} />
    </section>}<LicenceLifecycleSettings apiPrefix={apiPrefix} accountEndpoint={accountEndpoint} canManage={canDistribute} /></> : <>
      <div className="st-licence-scope"><details ref={accountFilter} className="st-picker" onKeyDown={(event) => { if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); event.currentTarget.open = false; event.currentTarget.querySelector<HTMLElement>("summary")?.focus(); } }}><summary className="st-button">{accountId ? accountName || "Selected account" : "All allowed accounts"}</summary><div className="st-popover"><AccountPicker endpoint={accountEndpoint} label="Account filter" emptyLabel="All allowed accounts" value={accountId} onChange={(id, name) => { setAccountId(id); setAccountName(name ?? ""); if (accountFilter.current) { accountFilter.current.open = false; accountFilter.current.querySelector<HTMLElement>("summary")?.focus(); } }} /></div></details><p className="st-muted">{mode === "inventory" ? "Seats held by each account. Delegation transfers existing seats; it does not create more." : "Device terms start on assignment. Released seats retain unused time."}</p></div>
      <DataTable key={`${mode}:${accountId}`} id={`licence-${mode}`} endpoint={endpoint} serverPaged scoped={false} cacheReads columns={mode === "inventory" ? inventoryColumns : consumptionColumns} refreshKey={revision} rowActions={(row) => mode === "inventory" ? [
        { label: "Assign to device", disabled: !canDistribute(row.organisationId) || Boolean(row.revoked) || Number(row.available) < 1, onClick: () => setAction({ kind: "assign", row }) },
        { label: "Delegate seats", disabled: !canDistribute(row.organisationId) || Boolean(row.revoked) || Number(row.available) < 1, onClick: () => setAction({ kind: "delegate", row }) },
        { label: "Revoke pack", destructive: true, disabled: !access?.canIssue || Boolean(row.revoked), onClick: () => setAction({ kind: "revoke", row }) },
      ] : [
        { label: "View on live map", href: `/app/devices?vehicle=${encodeURIComponent(String(row.deviceId))}` },
        { label: "Renew licence", disabled: !canDistribute(row.organisationId), onClick: () => setAction({ kind: "renew", row }) },
        { label: "Release seat", disabled: !canDistribute(row.organisationId), onClick: () => setAction({ kind: "release", row }) },
      ]} />
    </>}
    {action && <LicenceDialog key={`${action.kind}:${String(action.row?.id)}`} apiPrefix={apiPrefix} accountEndpoint={accountEndpoint} action={action} plans={plans} initialAccount={accountId} onClose={() => setAction(null)} onSaved={() => { clearScopedReads(); setAction(null); setNotice("Licence inventory updated."); setRevision((value) => value + 1); }} />}
  </>;
}

function LicenceDialog({ apiPrefix, accountEndpoint, action, plans, initialAccount, onClose, onSaved }: { apiPrefix: string; accountEndpoint: string; action: Action; plans: Plan[]; initialAccount: string; onClose: () => void; onSaved: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const requestIdentity = useRef<{ body: string; key: string } | null>(null);
  const { kind, row } = action;
  const [form, setForm] = useState({ organisationId: kind === "issue" ? initialAccount : "", plan: plans[0]?.code ?? "", quantity: 1, durationDays: 365, deviceId: "", packId: "" });
  const [busy, setBusy] = useState(false), [error, setError] = useState("");
  const [search, setSearch] = useState(""), [page, setPage] = useState(0), [options, setOptions] = useState<DataRow[]>([]), [total, setTotal] = useState(0), [loading, setLoading] = useState(false);
  const sourceAccount = String(row?.organisationId ?? "");
  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    dialog.current?.showModal();
    return () => previous?.focus();
  }, []);
  useEffect(() => {
    if (kind !== "assign" && kind !== "renew") return;
    const controller = new AbortController();
    const timer = setTimeout(async () => {
      setLoading(true);
      const params = new URLSearchParams({ organisationId: sourceAccount, page: String(page), size: "20", search });
      try {
        const response = await fetch(`${apiPrefix}${kind === "assign" ? "/devices" : ""}?${params}`, { cache: "no-store", signal: controller.signal });
        const value = await response.json(); if (!response.ok) throw Error(value?.message ?? "Available records could not be loaded.");
        if (!controller.signal.aborted) { setOptions(rowsFrom(value)); setTotal(Number(value.totalElements ?? 0)); }
      } catch (cause) { if (!controller.signal.aborted) { setError(cause instanceof Error ? cause.message : "Records unavailable."); setOptions([]); } }
      finally { if (!controller.signal.aborted) setLoading(false); }
    }, 250);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [kind, sourceAccount, page, search, apiPrefix]);
  const eligible = useMemo(() => kind === "renew" ? options.filter((item) => item.plan === row?.plan && !item.revoked && Number(item.available) > 0) : options, [kind, options, row?.plan]);
  async function submit(event: FormEvent) {
    event.preventDefault(); if (busy) return; setBusy(true); setError("");
    let path = "", body: Record<string, unknown> = {};
    if (kind === "issue") body = { plan: form.plan, organisationId: form.organisationId || null, quantity: Number(form.quantity), durationDays: Number(form.durationDays) };
    if (kind === "delegate") { path = `/${row?.id}/delegate`; body = { organisationId: form.organisationId, quantity: Number(form.quantity) }; }
    if (kind === "assign") { path = `/${row?.id}/assign`; body = { deviceId: form.deviceId }; }
    if (kind === "renew") { path = `/${form.packId}/renew`; body = { deviceId: row?.deviceId }; }
    if (kind === "revoke") path = `/${row?.id}/revoke`;
    if (kind === "release") path = `/devices/${row?.deviceId}/release`;
    try {
      const serialized = JSON.stringify(body), identity = path + serialized;
      if (requestIdentity.current?.body !== identity) requestIdentity.current = { body: identity, key: crypto.randomUUID() };
      const response = await fetch(`${apiPrefix}${path}`, { method: "POST", headers: { "content-type": "application/json", "Idempotency-Key": requestIdentity.current.key }, body: serialized });
      if (!response.ok) { const value = await response.json().catch(() => null); throw Error(value?.message ?? "Licence action could not be completed."); }
      onSaved();
    } catch (cause) { setError(cause instanceof Error ? cause.message : "Licence action failed."); }
    finally { setBusy(false); }
  }
  return <dialog ref={dialog} className="st-dialog st-native-dialog st-licence-dialog" onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }} aria-labelledby="licence-dialog-title">
    <form onSubmit={submit}><header><h2 id="licence-dialog-title">{labels[kind]}</h2><button type="button" className="st-icon-button" disabled={busy} aria-label="Close licence form" onClick={onClose}><FiX /></button></header>
      <div className="st-dialog-body">
        {error && <p className="st-error" role="alert">{error}</p>}
        {row && <p className="st-muted">{textOf(row.vehicle ?? row.organisationName)} · {textOf(row.planName)}</p>}
        {(kind === "issue" || kind === "delegate") && <div className="st-field"><span>{kind === "delegate" ? "Destination account" : "Account"}</span><AccountPicker endpoint={accountEndpoint} label={kind === "delegate" ? "Destination account" : "Account"} required={kind === "delegate"} emptyLabel={kind === "issue" ? "SmartTracker (default)" : "Select an account"} disabled={busy} value={form.organisationId} onChange={(organisationId) => setForm({ ...form, organisationId })} /></div>}
        {kind === "issue" && <label className="st-field"><span>Plan</span><select aria-label="Plan" className="st-input" required value={form.plan} onChange={(event) => setForm({ ...form, plan: event.target.value })}>{plans.map((plan) => <option key={plan.code} value={plan.code}>{plan.name}</option>)}</select></label>}
        {(kind === "issue" || kind === "delegate") && <label className="st-field"><span>Seats</span><input aria-label="Seats" className="st-input" type="number" min={1} max={kind === "delegate" ? Math.min(1000, Number(row?.available)) : 1000} step={1} required value={form.quantity} onChange={(event) => setForm({ ...form, quantity: Number(event.target.value) })} /></label>}
        {kind === "issue" && <label className="st-field"><span>Duration per seat (days)</span><input aria-label="Duration per seat (days)" className="st-input" type="number" min={1} max={3660} step={1} required value={form.durationDays} onChange={(event) => setForm({ ...form, durationDays: Number(event.target.value) })} /><small>The term starts when a seat is assigned to a device.</small></label>}
        {(kind === "assign" || kind === "renew") && <>
          <label className="st-field"><span>{kind === "assign" ? "Search this account’s vehicles" : "Search this account’s packs"}</span><input className="st-input" type="search" value={search} onChange={(event) => { setSearch(event.target.value); setPage(0); setForm({ ...form, deviceId: "", packId: "" }); }} /></label>
          <label className="st-field"><span>{kind === "assign" ? "Device" : "Renewal pack"}</span><select aria-label={kind === "assign" ? "Device" : "Renewal pack"} className="st-input" required disabled={loading} value={kind === "assign" ? form.deviceId : form.packId} onChange={(event) => setForm({ ...form, [kind === "assign" ? "deviceId" : "packId"]: event.target.value })}><option value="">{loading ? "Loading…" : eligible.length ? "Select a record" : "No eligible records on this page"}</option>{eligible.map((item) => <option key={String(item.id)} value={String(item.id)}>{kind === "assign" ? textOf(item.vehiclePlate ?? item.name) + " · " + textOf(item.imei) : textOf(item.planName) + " · " + textOf(item.available) + " available · " + textOf(item.durationDays) + " days"}</option>)}</select></label>
          <div className="st-pagination"><button className="st-button st-small" type="button" disabled={!page || loading} onClick={() => { setPage(page - 1); setForm({ ...form, deviceId: "", packId: "" }); }}>Previous results</button><span>{total} records</span><button className="st-button st-small" type="button" disabled={(page + 1) * 20 >= total || loading} onClick={() => { setPage(page + 1); setForm({ ...form, deviceId: "", packId: "" }); }}>Next results</button></div>
        </>}
        {kind === "release" && <p>Release this device’s seat to its account inventory. Unused time is preserved; expired or revoked time cannot be reused.</p>}
        {kind === "revoke" && <p>Revoke this pack and its delegated packs. Devices using these seats lose their entitlement. This action cannot be undone.</p>}
      </div>
      <footer><button className="st-button" type="button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" type="submit" disabled={busy || loading}>{busy ? "Saving…" : labels[kind]}</button></footer>
    </form>
  </dialog>;
}
