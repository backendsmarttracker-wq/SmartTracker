"use client";
import Link from "next/link";
import { useState } from "react";
import { FiPlus, FiX } from "react-icons/fi";
import PageHeader from "./PageHeader";
import DataTable, { type Column } from "./DataTable";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { canReadModule } from "./access";
import AccountPicker from "./AccountPicker";
import Modal from "./Modal";
import ConfirmDialog from "./ConfirmDialog";
import { geoRequest } from "./geo";
import { type DataRow } from "./data";
import styles from "./RecordDialogs.module.css";
const columns: Column[] = [{ key: "displayName", label: "Driver" }, { key: "email", label: "Email" }, { key: "organisationName", label: "Account", sortable: false }, { key: "enabled", label: "Access", render: (row) => row.enabled ? "Enabled" : "Disabled" }, { key: "scoreTotal", label: "Score", numeric: true, render: (row) => row.scoreTotal == null ? "—" : Number(row.scoreTotal).toLocaleString(undefined, { maximumFractionDigits: 0 }) }, { key: "scoreBand", label: "Band" }, { key: "totalTripsScored", label: "Scored trips", numeric: true }, { key: "lastScoredAt", label: "Last scored", render: (row) => row.lastScoredAt ? new Date(String(row.lastScoredAt)).toLocaleString() : "—" }];
export default function DriverRoster() {
  const { account, scope } = useWorkspace(); const canManage = account.roles.some((role) => ["SUPER_ADMIN", "ADMIN", "TENANT_ADMIN"].includes(role));
  const [revision, setRevision] = useState(0), [adding, setAdding] = useState(false), [access, setAccess] = useState<DataRow | null>(null), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const [form, setForm] = useState({ organisationId: scope?.length === 1 ? scope[0] : "", displayName: "", email: "", password: "" });
  async function save(event: React.FormEvent) {
    event.preventDefault(); if (busy) return; setBusy(true); setError("");
    try { await geoRequest(`/api/accounts/${encodeURIComponent(form.organisationId)}/users`, "POST", { displayName: form.displayName, email: form.email, password: form.password, role: "DRIVER" }); setAdding(false); setRevision((value) => value + 1); setForm({ ...form, displayName: "", email: "", password: "" }); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function changeAccess() {
    if (!access || busy) return; setBusy(true); setError("");
    try { await geoRequest(`/api/accounts/${access.organisationId}/users/${access.id}`, "PATCH", { enabled: !access.enabled }); setAccess(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <><PageHeader page={pageById("drivers")!} onRefresh={() => setRevision((value) => value + 1)} actions={<>{canReadModule(account, "video") && <Link className="st-button" href="/app/drivers/performance">View driver scores</Link>}{canManage && <button className="st-button st-primary" onClick={() => { setError(""); setAdding(true); }}><FiPlus />Add driver</button>}</>} />
    <DataTable id="driver-roster" endpoint="/api/fleet-ledger/drivers" columns={columns} serverPaged scoped refreshKey={revision} rowActions={(row) => [
      ...(typeof row.email === "string" ? [{ label: "Email driver", href: `mailto:${encodeURIComponent(row.email)}` }] : []),
      ...(canReadModule(account, "video") ? [{ label: "View scores", href: `/app/drivers/performance?driver=${encodeURIComponent(String(row.id))}` }] : []),
      ...(canManage && row.organisationId ? [{ label: row.enabled ? "Disable access" : "Enable access", onClick: () => { setError(""); setAccess(row); } }] : []),
    ]} />
    {adding && <Modal title="Add driver" size="md" busy={busy} onClose={() => setAdding(false)} className={styles.dialog}><header className={styles.head}><div className={styles.titles}><h2>Add driver</h2></div><button className="st-icon-button" aria-label="Close driver form" disabled={busy} onClick={() => setAdding(false)}><FiX /></button></header><form className={styles.form} onSubmit={save}><div className="st-dialog-body"><AccountPicker endpoint="/api/accounts" value={form.organisationId} onChange={(organisationId) => setForm({ ...form, organisationId })} required disabled={busy} /><div className={styles.grid}>
      <label className="st-field">Name<input className="st-input" required maxLength={120} value={form.displayName} onChange={(event) => setForm({ ...form, displayName: event.target.value })} /></label><label className="st-field">Email<input className="st-input" type="email" required maxLength={320} value={form.email} onChange={(event) => setForm({ ...form, email: event.target.value })} /></label><label className="st-field">Password<input className="st-input" type="password" autoComplete="new-password" minLength={15} maxLength={72} required value={form.password} onChange={(event) => setForm({ ...form, password: event.target.value })} /><small>At least 15 characters; maximum 72 UTF-8 bytes.</small></label>
    </div>{error && <p className="st-error" role="alert">{error}</p>}</div><footer className={styles.foot}><button className="st-button" type="button" disabled={busy} onClick={() => setAdding(false)}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Add driver"}</button></footer></form></Modal>}
    <ConfirmDialog open={!!access} title={access?.enabled ? "Disable driver access" : "Enable driver access"} message={`Change access for ${access?.displayName ?? "this driver"}? Disabling access revokes active sessions.`} confirmLabel={access?.enabled ? "Disable access" : "Enable access"} busy={busy} error={error} onConfirm={() => void changeAccess()} onClose={() => { if (!busy) setAccess(null); }} />
  </>;
}
