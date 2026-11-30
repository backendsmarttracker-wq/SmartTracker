"use client";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { FiPlus, FiX } from "react-icons/fi";
import AccountPicker from "./AccountPicker";
import PlatformGrantDialog from "./PlatformGrantDialog";
import DataTable, { type Column } from "./DataTable";
import { type DataRow, textOf } from "./data";
import { clearScopedReads } from "@/lib/scopedReadCache";
import registration from "./RegistrationForms.module.css";
import { ROLE_LABELS } from "@/lib/roleLabels";
type UserAction = { kind: "grants"; row: DataRow } | { kind: "create" | "access" | "delete"; row?: DataRow };

/** Platform roles are not tied to a tenant account. PLATFORM_SUPER_ADMIN is the unprotected super-administrator tier. */
const PLATFORM_ROLES = ["PLATFORM_SUPER_ADMIN", "PLATFORM_ADMIN"];

export default function AccountUsers({ endpoint, canManage, platform = false }: { endpoint: string; canManage: boolean; platform?: boolean }) {
  const [revision, setRevision] = useState(0), [action, setAction] = useState<UserAction | null>(null), [notice, setNotice] = useState("");
  const columns = useMemo<Column[]>(() => [{ key: "displayName", label: "Name" }, { key: "email", label: "Email" }, ...(platform ? [{ key: "organisationName", label: "Account", sortable: false, render: (row: DataRow) => row.organisationName ? String(row.organisationName) : Array.isArray(row.roles) && row.roles.some((role) => ["SUPER_ADMIN", "PLATFORM_SUPER_ADMIN", "PLATFORM_ADMIN"].includes(String(role))) ? "Platform" : "Account review required" }] : []), { key: "roles", label: "Role", sortable: false, render: (row) => Array.isArray(row.roles) ? row.roles.map((role) => ROLE_LABELS[String(role)] ?? String(role)).join(", ") : "—" }, { key: "enabled", label: "Access", render: (row) => row.enabled ? "Enabled" : "Disabled" }], [platform]);
  return <section className="st-form-stack" style={{ marginTop: 16 }}>{notice && <p role="status">{notice}</p>}
    <DataTable id={`account-users-${endpoint}`} endpoint={endpoint} serverPaged scoped={false} columns={columns} refreshKey={revision} actions={canManage ? <button className="st-button st-primary" onClick={() => setAction({ kind: "create" })}><FiPlus />Add user</button> : undefined} rowActions={canManage ? (row) => Array.isArray(row.roles) && row.roles.includes("SUPER_ADMIN") ? [{ label: "Protected root owner", disabled: true }] : [
      ...(platform && Array.isArray(row.roles) && row.roles.includes("PLATFORM_ADMIN") ? [{ label: "Manage platform access", onClick: () => setAction({ kind: "grants", row }) }] : []),
      { label: row.enabled ? "Disable access" : "Enable access", onClick: () => setAction({ kind: "access", row }) }, { label: "Delete user", destructive: true, onClick: () => setAction({ kind: "delete", row }) }
    ] : undefined} />
    {action?.kind === "grants" ? <PlatformGrantDialog id={String(action.row?.id)} onClose={() => setAction(null)} onSaved={() => { setAction(null); setRevision((current) => current + 1); setNotice("Platform access saved."); }} /> : action && <UserDialog platform={platform} action={action} endpoint={endpoint} onClose={() => setAction(null)} onSaved={() => { clearScopedReads(); setAction(null); setRevision((current) => current + 1); setNotice("User updated."); }} />}
  </section>;
}
function UserDialog({ action, endpoint, platform, onClose, onSaved }: { action: { kind: "create" | "access" | "delete"; row?: DataRow }; endpoint: string; platform: boolean; onClose: () => void; onSaved: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null), [form, setForm] = useState({ displayName: "", email: "", password: "", role: "VIEWER", organisationId: "" }), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const title = action.kind === "create" ? "Add user" : action.kind === "delete" ? "Delete user" : action.row?.enabled ? "Disable access" : "Enable access";
  useEffect(() => { const previous = document.activeElement as HTMLElement | null; dialog.current?.showModal(); return () => previous?.focus(); }, []);
  async function submit(event: FormEvent) { event.preventDefault(); if (busy) return; setBusy(true); setError("");
    try { const response = await fetch(endpoint + (action.row ? `/${action.row.id}` : ""), { method: action.kind === "create" ? "POST" : action.kind === "delete" ? "DELETE" : "PATCH", headers: { "content-type": "application/json" }, body: action.kind === "delete" ? undefined : JSON.stringify(action.kind === "create" ? { ...form, organisationId: PLATFORM_ROLES.includes(form.role) ? null : form.organisationId || null } : { enabled: !action.row?.enabled }) }); const data = await response.json().catch(() => null); if (!response.ok) throw Error(data?.message ?? "User could not be updated."); onSaved(); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "User could not be updated."); } finally { setBusy(false); }
  }
  return <dialog ref={dialog} className={`st-dialog st-native-dialog ${registration.shell}`} aria-labelledby="account-user-title" onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }}><form onSubmit={submit}><header><div><h2 id="account-user-title">{title}</h2><p>Identity, sign-in and account permissions</p></div><button type="button" className="st-icon-button" disabled={busy} aria-label="Close user form" onClick={onClose}><FiX /></button></header><div className="st-dialog-body">{error && <p role="alert" className="st-error">{error}</p>}
    {action.kind === "create" ? <>
      <label className="st-field"><span>Name</span><input className="st-input" required maxLength={120} disabled={busy} value={form.displayName} onChange={(event) => setForm({ ...form, displayName: event.target.value })} /></label>
      <label className="st-field"><span>Email</span><input className="st-input" type="email" required maxLength={320} disabled={busy} value={form.email} onChange={(event) => setForm({ ...form, email: event.target.value })} /></label>
      <label className="st-field"><span>Password</span><input className="st-input" type="password" aria-label="Password" aria-describedby="account-user-password-help" autoComplete="new-password" required minLength={15} maxLength={72} disabled={busy} value={form.password} onChange={(event) => setForm({ ...form, password: event.target.value })} /><small id="account-user-password-help">At least 15 characters; maximum 72 UTF-8 bytes.</small></label>
      <label className="st-field"><span>Role</span><select aria-label="Role" className="st-input" disabled={busy} value={form.role} onChange={(event) => setForm({ ...form, role: event.target.value })}>{[...(platform ? PLATFORM_ROLES : []), "TENANT_ADMIN", "FLEET_MANAGER", "VIEWER", "DRIVER"].map((role) => <option key={role} value={role}>{ROLE_LABELS[role] ?? role}</option>)}</select></label>
      {platform && !PLATFORM_ROLES.includes(form.role) && <div className="st-field"><span>Tenant account</span><AccountPicker compact endpoint="/api/admin/accounts" label="Tenant account" emptyLabel="Choose a tenant account" required disabled={busy} value={form.organisationId} onChange={(organisationId) => setForm({ ...form, organisationId })} /></div>}
    </> : <p>{title} for {textOf(action.row?.displayName)}? {action.kind === "delete" ? "This cannot be undone. Disable access to retain this user instead." : "Disabling access revokes the user's active sessions."}</p>}
  </div><footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : title}</button></footer></form></dialog>;
}
