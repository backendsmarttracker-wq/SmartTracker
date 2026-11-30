"use client";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { FiPlus, FiX } from "react-icons/fi";
import DataTable, { type Column } from "./DataTable";
import PageHeader from "./PageHeader";
import AccountPicker from "./AccountPicker";
import AccountUsers from "./AccountUsers";
import { pageById } from "./navigation";
import { textOf, type DataRow } from "./data";
import { useWorkspace } from "./WorkspaceContext";
import { canReadModule } from "./access";
import { clearScopedReads } from "@/lib/scopedReadCache";
import registration from "./RegistrationForms.module.css";

type Access = { canManage: boolean; canCreateTopLevel: boolean; ownAccountId: string | null; manageableAccountIds: string[]; canManageUsersGlobally: boolean; manageableUserAccountIds: string[]; canReadUsersGlobally: boolean; readableUserAccountIds: string[] };
type Action = { kind: "create" | "edit" | "status" | "delete"; row?: DataRow; parent?: string };
const plans = ["Basic + AI", "Video + AI", "Advanced + AI"];
export default function AccountWorkspace({ id }: { id?: string }) {
  const router = useRouter();
  const { admin, account, setScope } = useWorkspace(), endpoint = admin ? "/api/admin/accounts" : "/api/accounts", route = admin ? "/admin/organisations" : "/app/settings/accounts";
  const [access, setAccess] = useState<Access | null>(null), [action, setAction] = useState<Action | null>(null), [revision, setRevision] = useState(0), [notice, setNotice] = useState("");
  const [detail, setDetail] = useState<{ key: string; row?: DataRow; error?: string } | null>(null);
  const [tab, setTab] = useState("overview");
  const canManage = (target?: string) => Boolean(access && (access.canCreateTopLevel || (target ? access.manageableAccountIds.includes(target) : access.canManage)));
  const detailKey = `${account.id}:${endpoint}:${id}:${revision}`;
  useEffect(() => { const controller = new AbortController(); fetch(`${endpoint}/access`, { signal: controller.signal, cache: "no-store" }).then(async (response) => { if (!response.ok) throw Error(); return response.json(); }).then((value) => { if (!controller.signal.aborted) setAccess(value); }).catch(() => { if (!controller.signal.aborted) setAccess(null); }); return () => controller.abort(); }, [endpoint, account.id, revision]);
  useEffect(() => { if (!id) return; const controller = new AbortController(); fetch(`${endpoint}/${id}`, { signal: controller.signal, cache: "no-store" }).then(async (response) => { const data = await response.json(); if (!response.ok) throw Error(data?.message ?? "Account unavailable."); return data; }).then((row) => { if (!controller.signal.aborted) setDetail({ key: detailKey, row }); }).catch((error) => { if (!controller.signal.aborted) setDetail({ key: detailKey, error: error.message }); }); return () => controller.abort(); }, [endpoint, id, detailKey]);
  const columns = useMemo<Column[]>(() => [
    { key: "name", label: "Account", render: (row) => <Link className="st-link" href={`${route}/${row.id}`}>{textOf(row.name)}</Link> },
    { key: "slug", label: "Slug" }, { key: "adminEmail", label: "Contact", sortable: false },
    { key: "parentId", label: "Hierarchy", sortable: false, render: (row) => row.platformDefault ? "Default fleet" : row.parentId ? "Subaccount" : "Client account" },
    { key: "plan", label: "Plan", render: (row) => plans.includes(String(row.plan)) ? String(row.plan) : "Plan review required" },
    { key: "status", label: "Status" }, { key: "vehicleLimit", label: "Vehicle limit", numeric: true, render: row => row.platformDefault ? "Unlimited" : row.vehicleLimit == null ? "—" : Number(row.vehicleLimit).toLocaleString() },
    { key: "trialExpiresAt", label: "Trial ends", render: row => row.trialExpiresAt ? new Date(String(row.trialExpiresAt)).toLocaleString() : "—" },
    { key: "userLimit", label: "User limit", render: row => row.userLimit == null ? "—" : String(row.userLimit) },
  ], [route]);
  function saved() { clearScopedReads(); setAction(null); setRevision((current) => current + 1); setNotice("Account saved."); }
  const page = pageById(admin ? "accounts" : "managed-accounts")!;
  const row = detail?.key === detailKey ? detail.row : undefined;
  return <>
    <PageHeader page={page} tenant={false} onRefresh={() => setRevision((current) => current + 1)} actions={canManage(id) ? <button className="st-button st-primary" onClick={() => setAction({ kind: "create", parent: id })}><FiPlus />{id ? "Add subaccount" : "Add account"}</button> : undefined} />
    {notice && <p role="status">{notice}</p>}
    {id && row && <nav className="st-tabs" aria-label="Account sections" style={{ marginTop: 16 }}>{["overview", ...(canReadModule(account, "control") ? ["devices"] : []), ...(id && access && (access.canReadUsersGlobally || access.readableUserAccountIds.includes(id)) ? ["users"] : [])].map((value) => <button key={value} className={`st-button${tab === value ? " is-active" : ""}`} type="button" aria-pressed={tab === value} onClick={() => setTab(value)}>{value[0].toUpperCase()+value.slice(1)}</button>)}</nav>}
    {id ? <><Link className="st-link" href={route}>Back to accounts</Link>{detail?.key !== detailKey ? <p role="status">Loading account…</p> : detail.error ? <p role="alert" className="st-error">{detail.error}</p> : row && <section className="st-card" style={{ marginTop: 16 }}><div className="st-card-head"><h2>{textOf(row.name)}</h2>{canManage(id) && <button className="st-button" onClick={() => setAction({ kind: "edit", row })}>Edit account</button>}</div>{tab === "overview" && <div className="st-card-body"><dl className="st-detail-fields">{[...columns.slice(1).filter((column) => column.key !== "parentId"), { key: "parentId", label: "Parent account" }].map((column) => <div key={column.label}><dt>{column.label}</dt><dd>{column.key === "parentId" ? row.parentId ? <Link className="st-link" href={`${route}/${row.parentId}`}>View parent account</Link> : "Top-level account" : textOf(row[column.key])}</dd></div>)}</dl><p className="st-muted">Plan labels do not activate devices. Allocate seats through Licences.</p></div>}</section>}</> : <DataTable id="account-directory" endpoint={endpoint} columns={columns} serverPaged scoped={false} refreshKey={revision} rowActions={(item) => [
      { label: "Open account", href: `${route}/${item.id}` },
      { label: "View fleet", onClick: () => { setScope([String(item.id)]); router.push("/app/map"); } },
      ...(canManage(String(item.id)) ? [{ label: "Add subaccount", onClick: () => setAction({ kind: "create", parent: String(item.id) }) }, { label: "Edit account", onClick: () => setAction({ kind: "edit", row: item }) }, { label: item.status === "Suspended" ? "Reactivate account" : "Suspend account", disabled: Boolean(item.platformDefault), onClick: () => setAction({ kind: "status", row: item }) }, { label: "Delete empty account", destructive: true, disabled: Boolean(item.platformDefault), onClick: () => setAction({ kind: "delete", row: item }) }] : []),
    ]} />}
    {id && row && <>

      {tab === "devices" && <DataTable id={`account-devices-${id}`} endpoint={`${endpoint}/${id}/devices`} columns={[{key:"vehiclePlate",label:"Vehicle"},{key:"name",label:"Name"},{key:"imei",label:"IMEI"},{key:"deviceType",label:"Type"},{key:"status",label:"Status"}]} serverPaged scoped={false} deviceRows refreshKey={revision} />}
      {tab === "users" && <AccountUsers endpoint={`${endpoint}/${id}/users`} canManage={Boolean(access && (access.canManageUsersGlobally || access.manageableUserAccountIds.includes(id)))} />}
    </>}
    {action && access && <AccountDialog action={action} access={access} endpoint={endpoint} canIssueTrial={account.roles.includes("SUPER_ADMIN")} onClose={() => setAction(null)} onSaved={saved} />}
  </>;
}
/** Account slugs are lowercase letters, digits and single hyphens; typing keeps a trailing hyphen until blur. */
function slugify(value: string, typing = false) {
  const slug = value.normalize("NFKD").replace(/[̀-ͯ]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+/, "").slice(0, 120);
  return typing ? slug : slug.replace(/-+$/, "");
}
function AccountDialog({ action, access, endpoint, canIssueTrial, onClose, onSaved }: { action: Action; access: Access; endpoint: string; canIssueTrial: boolean; onClose: () => void; onSaved: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null), row = action.row;
  const [form, setForm] = useState({ name: String(row?.name ?? ""), slug: String(row?.slug ?? ""), adminEmail: String(row?.adminEmail ?? ""), parentId: action.parent ?? "", plan: plans.includes(String(row?.plan)) ? String(row?.plan) : plans[0], vehicleLimit: Number(row?.vehicleLimit ?? 10) });
  const [busy, setBusy] = useState(false), [error, setError] = useState(""), [slugEdited, setSlugEdited] = useState(Boolean(row?.slug));
  const [liveTrial, setLiveTrial] = useState(false), [trialDays, setTrialDays] = useState(14);
  const title = action.kind === "delete" ? "Delete empty account" : action.kind === "status" ? row?.status === "Suspended" ? "Reactivate account" : "Suspend account" : action.kind === "edit" ? "Edit account" : action.parent ? "Add subaccount" : "Add account";
  useEffect(() => { const previous = document.activeElement as HTMLElement | null; dialog.current?.showModal(); return () => previous?.focus(); }, []);
  async function submit(event: FormEvent) { event.preventDefault(); if (busy) return; setBusy(true); setError("");
    const payload = { ...form, slug: slugify(form.slug || form.name), adminEmail: form.adminEmail.trim(), name: form.name.trim() };
    const body = action.kind === "status" ? { status: row?.status === "Suspended" ? "Active" : "Suspended", vehicleLimit: 0 } : action.kind === "edit" ? { name: form.name.trim(), adminEmail: form.adminEmail.trim(), plan: form.plan, vehicleLimit: form.vehicleLimit } : { ...payload, vehicleLimit: liveTrial ? 5 : form.vehicleLimit, parentId: form.parentId || null, ...(liveTrial ? { trialDays } : {}) };
    try { const response = await fetch(endpoint + (row ? `/${row.id}` : ""), { method: action.kind === "delete" ? "DELETE" : row ? "PUT" : "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body) }); const data = await response.json().catch(() => null); if (!response.ok) throw Error(data?.message ?? "Account could not be saved."); onSaved(); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "Account could not be saved."); } finally { setBusy(false); }
  }
  return <dialog ref={dialog} className={`st-dialog st-native-dialog ${registration.shell}`} aria-labelledby="account-form-title" onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }}><form onSubmit={submit}><header><div><h2 id="account-form-title">{title}</h2><p>Account identity, ownership and access</p></div><button type="button" className="st-icon-button" disabled={busy} aria-label="Close account form" onClick={onClose}><FiX /></button></header><div className="st-dialog-body">
    {error && <p role="alert" className="st-error">{error}</p>}
    {action.kind === "delete" ? <p>Delete {textOf(row?.name)} only if it has no child accounts or retained records. Use Suspend to retain account data. This cannot be undone.</p> : action.kind === "status" ? <p>{row?.status === "Suspended" ? "Reactivate" : "Suspend"} {textOf(row?.name)} and access through its descendant accounts. Existing records and licence dates are retained.</p> : <>
      <label className="st-field"><span>Account name</span><input className="st-input" required maxLength={200} disabled={busy || Boolean(row?.platformDefault)} value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value, ...(action.kind === "create" && !slugEdited ? { slug: slugify(event.target.value) } : {}) })} /></label>
      {action.kind === "create" && <><label className="st-field"><span>Slug</span><input className="st-input" aria-label="Slug" aria-describedby="account-slug-help" required minLength={2} maxLength={120} disabled={busy} value={form.slug} onChange={(event) => { setSlugEdited(true); setForm({ ...form, slug: slugify(event.target.value, true) }); }} onBlur={() => setForm((current) => ({ ...current, slug: slugify(current.slug) }))} /><small id="account-slug-help">Filled from the account name. Lowercase letters, numbers and hyphens.</small></label><label className="st-field"><span>Contact email</span><input className="st-input" type="email" required maxLength={320} disabled={busy} value={form.adminEmail} onChange={(event) => setForm({ ...form, adminEmail: event.target.value })} /></label><div className="st-field"><span>Parent account</span><AccountPicker compact endpoint={endpoint} required={!access.canCreateTopLevel} disabled={busy} value={form.parentId} onChange={(parentId) => setForm({ ...form, parentId })} /></div></>}
      <label className="st-field"><span>Plan label</span><select className="st-input" aria-label="Plan label" aria-describedby="account-plan-help" disabled={busy} value={form.plan} onChange={(event) => setForm({ ...form, plan: event.target.value })}>{plans.map((plan) => <option key={plan}>{plan}</option>)}</select><small id="account-plan-help">Device access requires active licence seats.</small></label>
      {action.kind === "create" && canIssueTrial && <fieldset><legend>Account access</legend><label className="st-field"><span>Access type</span><select className="st-input" disabled={busy} value={liveTrial ? "trial" : "standard"} onChange={event => setLiveTrial(event.target.value === "trial")}><option value="standard">Standard account</option><option value="trial">Live trial · real vehicles</option></select></label>{liveTrial && <><label className="st-field"><span>Trial duration (days)</span><input className="st-input" required type="number" min={1} max={365} step={1} value={trialDays} disabled={busy} onChange={event => setTrialDays(Number(event.target.value))} list="trial-duration-examples" /><datalist id="trial-duration-examples">{[7,14,30,60,90].map(days => <option key={days} value={days} />)}</datalist></label><p>5 vehicles · 3 active users. The trial starts when you create the account and ends automatically after {trialDays || 14} days. Five licence seats for the selected plan are issued with the account. Add users from the account’s Users tab and assign seats to its real trackers from Licences.</p></>}</fieldset>}
      <label className="st-field"><span>Vehicle limit</span><input className="st-input" required type="number" min={1} max={row?.trialExpiresAt ? 5 : 1000000} step={1} disabled={busy || liveTrial} value={liveTrial ? 5 : form.vehicleLimit} onChange={(event) => setForm({ ...form, vehicleLimit: Number(event.target.value) })} /></label>
      {action.kind === "create" && <p className="st-muted">The contact email does not create a login. After saving, open the account and use its Users tab to add the administrator and other users with their roles.</p>}
    </>}
  </div><footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : title}</button></footer></form></dialog>;
}
