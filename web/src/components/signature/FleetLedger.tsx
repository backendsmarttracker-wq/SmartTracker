"use client";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { FiPlus, FiX } from "react-icons/fi";
import PageHeader from "./PageHeader";
import DataTable, { type Column } from "./DataTable";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { type DataRow } from "./data";
import DevicePicker from "./DevicePicker";
import AccountPicker from "./AccountPicker";
import { clearScopedReads } from "@/lib/scopedReadCache";
import styles from "./ScheduledReports.module.css";
import { useConfirm } from "./ConfirmDialog";
/** "IN_PROGRESS" → "In progress". */
function statusLabel(value: string) { const text = value.replaceAll("_", " ").toLowerCase(); return text ? text.charAt(0).toUpperCase() + text.slice(1) : "—"; }
/** ISO day → "3 Nov 2026" in the viewer's locale; anything else is shown as given. */
function formatDay(value: unknown) {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}/.test(value)) return value == null || value === "" ? "—" : String(value);
  const date = new Date(`${value.slice(0, 10)}T12:00:00`);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" });
}
import Link from "next/link";
type Field = { key: string; label: string; type?: string; required?: boolean; options?: string[]; max?: number };
type Config = { page: string; title: string; fields: Field[]; columns: Column[] };
const plate: Field = { key: "vehiclePlate", label: "Vehicle registration", max: 50 };
const device: Field = { key: "deviceId", label: "Linked device", type: "device" };
const contact: Field[] = [{ key: "contactPhone", label: "Contact phone", type: "tel", max: 30 }, { key: "contactEmail", label: "Contact email", type: "email", max: 320 }, { key: "address", label: "Address", type: "textarea", max: 2000 }];
const configs: Record<string, Config> = {
  maintenance: { page: "work-orders", title: "work order", fields: [{ key: "task", label: "Task", required: true, max: 200 }, { key: "organisationId", label: "Account", type: "account" }, device, { ...plate, max: 32 }, { key: "status", label: "Status", options: ["PENDING", "IN_PROGRESS", "DONE", "OVERDUE", "COMPLETED", "CANCELLED"] }, { key: "dueDate", label: "Due date", type: "date" }, { key: "cost", label: "Cost", type: "number" }, { key: "notes", label: "Notes", type: "textarea", max: 4000 }], columns: [{ key: "task", label: "Task" }, { key: "vehiclePlate", label: "Vehicle" }, { key: "dueDate", label: "Due date", render: row => formatDay(row.dueDate) }, { key: "status", label: "Status", render: row => <span className={`st-status ${["DONE", "COMPLETED"].includes(String(row.status)) ? "st-status-moving" : String(row.status) === "OVERDUE" ? "st-status-stopped" : String(row.status) === "IN_PROGRESS" ? "st-status-idle" : ""}`}>{statusLabel(String(row.status ?? ""))}</span> }, { key: "cost", label: "Cost", numeric: true, render: row => row.cost == null ? "—" : Number(row.cost).toLocaleString("en-NG", { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }] },
  vendors: { page: "vendors", title: "vendor", fields: [{ key: "name", label: "Vendor name", required: true, max: 200 }, { key: "vendorType", label: "Type", options: ["FUEL", "MAINTENANCE", "TYRES", "INSURANCE", "CCTV", "OTHER"] }, { key: "contactName", label: "Contact name", max: 120 }, ...contact], columns: [{ key: "name", label: "Vendor" }, { key: "vendorType", label: "Type" }, { key: "contactName", label: "Contact" }, { key: "contactPhone", label: "Phone" }, { key: "contactEmail", label: "Email" }] },
  expenses: { page: "expenses", title: "expense", fields: [plate, device, { key: "category", label: "Category", options: ["FUEL", "TOLL", "MAINTENANCE", "TYRE", "INSURANCE", "OTHER"] }, { key: "amount", label: "Amount", type: "number", required: true }, { key: "currency", label: "Currency", options: ["NGN", "USD", "KES", "GHS", "ZAR", "EUR", "GBP"] }, { key: "expenseDate", label: "Expense date", type: "date", required: true }, { key: "description", label: "Description", type: "textarea", max: 2000 }], columns: [{ key: "vehiclePlate", label: "Vehicle" }, { key: "category", label: "Category" }, { key: "expenseDate", label: "Date" }, { key: "amount", label: "Amount", numeric: true }, { key: "currency", label: "Currency" }, { key: "description", label: "Description" }] },
  documents: { page: "documents", title: "document", fields: [{ key: "title", label: "Document title", required: true, max: 200 }, { key: "docType", label: "Type", options: ["INSURANCE", "REGISTRATION", "PERMIT", "INSPECTION", "LICENCE", "OTHER"] }, plate, device, { key: "expiryDate", label: "Expiry date", type: "date" }, { key: "file", label: "Document file", type: "file" }], columns: [{ key: "title", label: "Document" }, { key: "vehiclePlate", label: "Vehicle" }, { key: "docType", label: "Type" }, { key: "expiryDate", label: "Expires" }, { key: "status", label: "Status" }] },
  consigners: { page: "consigners", title: "consigner", fields: [{ key: "name", label: "Name", required: true, max: 200 }, { key: "consignerType", label: "Type", options: ["CONSIGNOR", "CONSIGNEE", "BOTH"] }, ...contact], columns: [{ key: "name", label: "Consigner" }, { key: "consignerType", label: "Type" }, { key: "contactPhone", label: "Phone" }, { key: "contactEmail", label: "Email" }, { key: "address", label: "Address" }] },
  elock: { page: "elock", title: "lock record", fields: [{ key: "lockSerial", label: "Lock serial", required: true, max: 100 }, device, { key: "notes", label: "Notes", type: "textarea", max: 2000 }], columns: [{ key: "lockSerial", label: "Lock serial" }, { key: "deviceName", label: "Device" }, { key: "status", label: "Reported status" }, { key: "lastEventAt", label: "Last event" }, { key: "notes", label: "Notes" }] },
  tyres: { page: "tyres", title: "tyre", fields: [plate, device, { key: "position", label: "Position", required: true, max: 50 }, { key: "brand", label: "Brand", max: 100 }, { key: "serialNo", label: "Serial number", max: 100 }, { key: "status", label: "Condition", options: ["GOOD", "WORN", "DAMAGED", "REPLACED"] }, { key: "pressurePsi", label: "Pressure (psi)", type: "number" }, { key: "installedAt", label: "Installed", type: "date" }, { key: "nextCheckDate", label: "Next check", type: "date" }, { key: "notes", label: "Notes", type: "textarea", max: 2000 }], columns: [{ key: "vehiclePlate", label: "Vehicle" }, { key: "position", label: "Position" }, { key: "brand", label: "Brand" }, { key: "serialNo", label: "Serial" }, { key: "status", label: "Condition" }, { key: "pressurePsi", label: "Pressure (psi)", numeric: true }, { key: "nextCheckDate", label: "Next check" }] },
};
// Mirrors the sortable properties accepted by /api/fleet-ledger/[kind].
const serverSortable: Record<string, string[]> = {
  vendors: ["name", "contactName", "contactPhone", "contactEmail"],
  expenses: ["vehiclePlate", "expenseDate", "amount", "description"],
  documents: ["title", "vehiclePlate", "expiryDate"],
  consigners: ["name", "contactPhone", "contactEmail", "address"],
  elock: ["lockSerial", "lastEventAt", "notes"],
  tyres: ["vehiclePlate", "position", "brand", "serialNo", "pressurePsi", "nextCheckDate"],
};
export default function FleetLedger({ kind }: { kind: string }) {
  const { account, scope } = useWorkspace();
  return <Ledger key={JSON.stringify([kind,account.id,account.roles,account.moduleAccess,scope])} kind={kind} />;
}
function Ledger({ kind }: { kind: string }) {
  const [confirm, confirmation] = useConfirm();
  const config = configs[kind], { account, scope } = useWorkspace();
  const canWrite = account.roles.includes("SUPER_ADMIN") || (account.roles.some((role) => ["ADMIN", "FLEET_MANAGER", "TENANT_ADMIN"].includes(role)) && (!account.moduleAccess || account.moduleAccess.maintenance === "WRITE"));
  const [editing, setEditing] = useState<DataRow | null>(null), [open, setOpen] = useState(false), [values, setValues] = useState<Record<string, string>>({}), [file, setFile] = useState<File | null>(null), [saving, setSaving] = useState(false), [error, setError] = useState(""), [notice, setNotice] = useState(""), [revision, setRevision] = useState(0);
  const dialog = useRef<HTMLDialogElement>(null), deleteDialog = useRef<HTMLDialogElement>(null);
  const [pendingDelete,setPendingDelete]=useState<DataRow | null>(null);
  useEffect(()=>{if(pendingDelete)deleteDialog.current?.showModal();else deleteDialog.current?.close();},[pendingDelete]);
  const [workStatus,setWorkStatus]=useState("");
  useEffect(() => { if (open) dialog.current?.showModal(); else dialog.current?.close(); }, [open]);
  const columns = useMemo(() => kind === "maintenance" ? config.columns : config.columns.map((column) => serverSortable[kind]?.includes(column.key) ? column : { ...column, sortable: false }), [config.columns, kind]);
  async function changeWorkStatus(row: DataRow, status: string) {
    if (status === "CANCELLED" && !await confirm({ title: "Cancel work order", message: `Cancel ${row.task ?? "this work order"}?`, confirmLabel: "Cancel work order" })) return;
    setError("");
    try {
      const body = Object.fromEntries(config.fields.map((field) => [field.key, field.key === "status" ? status : row[field.key] ?? null]));
      const response = await fetch(`/api/maintenance/${row.id}`, { method: "PUT", headers: { "content-type": "application/json" }, body: JSON.stringify(body) });
      const result = await response.json().catch(() => null); if (!response.ok) throw new Error(result?.message ?? "The work order could not be updated.");
      clearScopedReads(); setRevision((value) => value + 1); setNotice("Work order updated.");
    } catch (failure) { setError((failure as Error).message); }
  }
  function add(row?: DataRow) { setEditing(row ?? null); setValues(Object.fromEntries(config.fields.filter((field) => field.type !== "file").map((field) => [field.key, row && row[field.key] != null ? String(row[field.key]) : field.options?.[0] ?? (field.type === "account" && scope?.length === 1 ? scope[0] : field.type === "date" && field.required ? new Date().toISOString().slice(0, 10) : "")]))); setFile(null); setError(""); setOpen(true); }
  async function save(event: FormEvent) {
    event.preventDefault(); if (saving) return; setSaving(true); setError("");
    try {
      const body: DataRow = Object.fromEntries(config.fields.filter((field) => field.type !== "file" && values[field.key] !== "").map((field) => [field.key, field.type === "number" ? Number(values[field.key]) : values[field.key]?.trim()]));
      if (kind === "elock") body.status = editing?.status ?? "UNKNOWN"; if (editing && kind === "documents") body.fileUrl = editing.fileUrl;
      if (file) { const data = new FormData(); data.set("file", file); const response = await fetch("/api/documents/upload", { method: "POST", body: data }); const result = await response.json().catch(() => null); if (!response.ok) throw Error(result?.message ?? "The document could not be uploaded."); body.fileUrl = result.fileUrl ?? result.url; if (!body.fileUrl) throw Error("The upload returned no file URL."); }
      const response = await fetch(`/api/${kind}${editing ? `/${editing.id}` : ""}`, { method: editing ? "PUT" : "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body) }); const result = await response.json().catch(() => null); if (!response.ok) throw Error(result?.message ?? `The ${config.title} could not be saved.`);
      setOpen(false); clearScopedReads(); setRevision((value) => value + 1); setNotice(`${config.title[0].toUpperCase()}${config.title.slice(1)} saved.`);
    } catch (cause) { setError(cause instanceof Error ? cause.message : "The record could not be saved."); } finally { setSaving(false); }
  }
  function remove(row: DataRow) { setError(""); setPendingDelete(row); }
  async function confirmDelete(event: FormEvent) {
    event.preventDefault(); if (!pendingDelete || saving) return; setSaving(true);setError("");
    try { const response = await fetch(`/api/${kind}/${pendingDelete.id}`, { method: "DELETE" }); if (!response.ok) { const result = await response.json().catch(() => null); throw Error(result?.message ?? "The record could not be deleted."); } clearScopedReads();setPendingDelete(null);setRevision((value)=>value+1);setNotice("Record deleted."); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "The record could not be deleted."); } finally { setSaving(false); }
  }
  return <>
    <PageHeader page={pageById(config.page)!} onRefresh={() => setRevision((value) => value + 1)} actions={<>{kind === "maintenance" && <Link className="st-button" href="/app/maintenance/schedules">Service schedules</Link>}{canWrite && <button className="st-button st-primary" onClick={() => add()}><FiPlus />Add {config.title}</button>}</>} />
    {error && !open && !pendingDelete && <p className="st-error" role="alert">{error}</p>}{notice && <p className={styles.notice} role="status">{notice}</p>}
    <DataTable key={kind === "maintenance" ? workStatus : kind} id={`ledger-${kind}`} endpoint={kind === "maintenance" ? `/api/maintenance?status=${encodeURIComponent(workStatus)}` : `/api/fleet-ledger/${kind}`} serverPaged columns={columns} searchable={kind === "maintenance"} scoped refreshKey={revision} onEdit={canWrite ? add : undefined} onDelete={canWrite ? (row) => void remove(row) : undefined} deviceRows={config.fields.some((field) => field.type === "device")} mapIdKey="deviceId" actions={kind === "maintenance" ? <select className="st-input" style={{ width: "auto", minWidth: 150 }} aria-label="Work order status" value={workStatus} onChange={(event)=>setWorkStatus(event.target.value)}><option value="">All statuses</option>{["PENDING","IN_PROGRESS","DONE","COMPLETED","OVERDUE","CANCELLED"].map((value)=><option key={value} value={value}>{statusLabel(value)}</option>)}</select> : undefined} rowActions={kind === "maintenance" && canWrite ? (row) => [
      { label: "Mark in progress", disabled: row.status === "IN_PROGRESS", onClick: () => { void changeWorkStatus(row, "IN_PROGRESS"); } },
      { label: "Mark completed", disabled: ["DONE", "COMPLETED"].includes(String(row.status)), onClick: () => { void changeWorkStatus(row, "COMPLETED"); } },
      { label: "Cancel work order", destructive: true, disabled: row.status === "CANCELLED", onClick: () => { void changeWorkStatus(row, "CANCELLED"); } },
    ] : kind === "documents" ? (row) => typeof row.fileUrl === "string" && row.fileUrl.startsWith("/api/") ? [{ label: "Download document", href: row.fileUrl }] : [] : undefined} />
    {confirmation}
    <dialog ref={deleteDialog} className={`${styles.dialog} st-modal-sm`} aria-labelledby="ledger-delete-title" onCancel={(event)=>{if(saving)event.preventDefault();else setPendingDelete(null);}} onClose={()=>setPendingDelete(null)}><header><h2 id="ledger-delete-title">Delete {config.title}</h2><button className="st-icon-button" aria-label="Close deletion confirmation" disabled={saving} onClick={()=>setPendingDelete(null)}><FiX /></button></header><form onSubmit={confirmDelete}><div className={styles.body}><p>Delete this {config.title}? This cannot be undone.</p>{error && <p className="st-error" role="alert">{error}</p>}</div><footer><button type="button" className="st-button" disabled={saving} onClick={()=>setPendingDelete(null)}>Close</button><button className="st-button st-primary" disabled={saving}>{saving ? "Deleting…" : "Delete record"}</button></footer></form></dialog>
    <dialog ref={dialog} aria-labelledby={`${kind}-record-title`} className={`${styles.dialog}${kind === "maintenance" ? " st-maintenance-dialog" : ""}`} onCancel={(event) => { if (saving) event.preventDefault(); else setOpen(false); }} onClose={() => setOpen(false)}><header><h2 id={`${kind}-record-title`}>{editing ? "Edit" : "Add"} {config.title}</h2><button className="st-icon-button" aria-label="Close record form" disabled={saving} onClick={() => setOpen(false)}><FiX /></button></header><form onSubmit={save}><div className={styles.body}>{error && <p className="st-error" role="alert">{error}</p>}<fieldset disabled={saving} className={styles.grid}>{config.fields.map((field, index) => <label key={field.key} className={field.type === "textarea" || field.type === "file" || (kind === "maintenance" && ["task","organisationId"].includes(field.key)) ? styles.wide : ""}>{field.label}{field.type === "file" ? <input type="file" accept=".pdf,.doc,.docx,.xls,.xlsx,.csv,.txt,.png,.jpg,.jpeg" onChange={(event) => setFile(event.target.files?.[0] ?? null)} /> : field.type === "textarea" ? <textarea maxLength={field.max} value={values[field.key] ?? ""} onChange={(event) => setValues({ ...values, [field.key]: event.target.value })} /> : field.type === "account" ? <AccountPicker endpoint="/api/accounts" label={field.label} emptyLabel={account.roles.includes("SUPER_ADMIN") ? "SmartTracker (default)" : "Your account"} value={values[field.key] ?? ""} disabled={saving || Boolean(editing)} onChange={(value) => setValues((current) => ({ ...current, [field.key]: value }))} /> : field.type === "device" ? <DevicePicker label={field.label} module="maintenance" value={values[field.key] ?? ""} required={field.required} disabled={saving} onChange={(deviceId) => setValues((current) => ({ ...current, [field.key]: deviceId }))} /> : field.options ? <select aria-label={field.label} required={field.required} value={values[field.key] ?? ""} onChange={(event) => setValues({ ...values, [field.key]: event.target.value })}>{field.options.map((value) => <option key={value}>{value}</option>)}</select> : <input autoFocus={index === 0} required={field.required} maxLength={field.max} type={field.type ?? "text"} min={field.type === "number" ? 0 : undefined} step={field.type === "number" ? "any" : undefined} value={values[field.key] ?? ""} onChange={(event) => setValues({ ...values, [field.key]: event.target.value })} />}</label>)}</fieldset></div><footer><button type="button" className="st-button" disabled={saving} onClick={() => setOpen(false)}>Close</button><button className="st-button st-primary" disabled={saving}>{saving ? "Saving…" : "Save record"}</button></footer></form></dialog>
  </>;
}
