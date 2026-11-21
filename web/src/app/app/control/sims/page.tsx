"use client";
import { useState } from "react";
import { FiPlus, FiUpload, FiX } from "react-icons/fi";
import DataTable, { type Column } from "@/components/signature/DataTable";
import PageHeader from "@/components/signature/PageHeader";
import ImportDialog from "@/components/signature/ImportDialog";
import Modal from "@/components/signature/Modal";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import { pageById } from "@/components/signature/navigation";
import { type DataRow } from "@/components/signature/data";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { geoRequest } from "@/components/signature/geo";
import styles from "@/components/signature/RecordDialogs.module.css";
const columns: Column[] = [{ key: "number", label: "SIM number" }, { key: "carrier", label: "Carrier", render: (row) => <>{String(row.carrier ?? "—")}{row.invalidCarrier && <span className="st-error" title="The carrier looks like an email address"> Check carrier</span>}</> }, { key: "iccid", label: "ICCID" }, { key: "vehicle", label: "Linked vehicle" }, { key: "imei", label: "Device IMEI" }, { key: "status", label: "Status" }, { key: "lastSeen", label: "Last seen", render: (row) => row.lastSeen ? new Date(String(row.lastSeen)).toLocaleString() : "Never" }, { key: "duplicate", label: "Warnings", render: (row) => row.duplicate ? <span className="st-error">Duplicate number</span> : "—" }];
export default function SimCardsPage() {
  const { scope } = useWorkspace(); const [revision, setRevision] = useState(0), [editor, setEditor] = useState<DataRow | null>(null), [importing, setImporting] = useState(false), [action, setAction] = useState<{ row: DataRow; unlink: boolean } | null>(null), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const [warning, setWarning] = useState("all");
  const query = new URLSearchParams(); scope?.forEach((id) => query.append("organisationId", id));
  function edit(row?: DataRow) { setError(""); setEditor(row ? { ...row } : { number: "", carrier: "", iccid: "" }); }
  function path(row: DataRow) { return `/api/sim-inventory/${row.source}/${row.sourceId}`; }
  async function save(event: React.FormEvent) {
    event.preventDefault(); if (!editor || busy) return; setBusy(true); setError("");
    try { await geoRequest(editor.source ? path(editor) : "/api/sim-inventory", editor.source ? "PUT" : "POST", { number: editor.number, carrier: editor.carrier, iccid: editor.iccid || null }); setEditor(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function confirm() {
    if (!action || busy) return; setBusy(true); setError("");
    try { await geoRequest(path(action.row) + (action.unlink ? "/unlink" : ""), action.unlink ? "POST" : "DELETE"); setAction(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <><PageHeader page={pageById("sims")!} actions={<button className="st-button st-primary" onClick={() => edit()}><FiPlus />Add SIM</button>} />
    {error && !editor && !action && <p role="alert" className="st-error">{error}</p>}
    <div className="st-table-tools"><label className="st-field">Warnings<select className="st-input" value={warning} onChange={(event) => setWarning(event.target.value)}><option value="all">All SIM cards</option><option value="duplicates">Duplicate numbers</option><option value="carrier">Invalid carriers</option></select></label><p>Warnings are shown for review. Existing values are kept until you edit them.</p></div>
    <DataTable id="sim-inventory" endpoint={`/api/sim-inventory?${query}`} scoped refreshKey={revision} columns={columns} rowFilter={(row) => scope?.length !== 0 && (warning === "all" || (warning === "duplicates" ? !!row.duplicate : !!row.invalidCarrier))} onEdit={edit} onDelete={(row) => { setError(""); setAction({ row, unlink: false }); }} rowActions={(row) => row.deviceId ? [{ label: "Show vehicle", href: `/app/devices?vehicle=${row.deviceId}` }, { label: "Unlink SIM", onClick: () => { setError(""); setAction({ row, unlink: true }); } }] : []} actions={<button className="st-button" onClick={() => setImporting(true)}><FiUpload />Import</button>} />
    {editor && <Modal title={editor.source ? "Edit SIM" : "Add SIM"} size="md" busy={busy} onClose={() => setEditor(null)} className={styles.dialog}><header className={styles.head}><div className={styles.titles}><h2>{editor.source ? "Edit SIM" : "Add SIM"}</h2><p>{String(editor.vehicle ?? "Unlinked SIM inventory")}</p></div><button className="st-icon-button" onClick={() => setEditor(null)} disabled={busy} aria-label="Close SIM editor"><FiX /></button></header><form className={styles.form} onSubmit={save}><div className="st-dialog-body"><div className={styles.grid}>
      <label className="st-field">SIM number<input className="st-input" required maxLength={24} value={String(editor.number ?? "")} onChange={(event) => setEditor({ ...editor, number: event.target.value })} /></label><label className="st-field">Carrier<input className="st-input" required maxLength={120} value={String(editor.carrier ?? "")} onChange={(event) => setEditor({ ...editor, carrier: event.target.value })} /></label><label className="st-field">ICCID<input className="st-input" pattern="[0-9]{8,24}" value={String(editor.iccid ?? "")} onChange={(event) => setEditor({ ...editor, iccid: event.target.value })} /></label>
    </div>{error && <p className="st-error" role="alert">{error}</p>}</div><footer className={styles.foot}><button className="st-button" type="button" disabled={busy} onClick={() => setEditor(null)}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save SIM"}</button></footer></form></Modal>}
    <ConfirmDialog open={!!action} title={action?.unlink ? "Unlink SIM" : "Delete SIM"} message={action?.unlink ? `Unlink ${action.row.number} from ${action.row.vehicle}? The SIM stays in inventory.` : `Delete ${action?.row.number ?? "this SIM"}? A linked device will keep its recorded history.`} confirmLabel={action?.unlink ? "Unlink SIM" : "Delete SIM"} busy={busy} error={error} onConfirm={() => void confirm()} onClose={() => { if (!busy) setAction(null); }} />
    {importing && <ImportDialog title="Import SIM cards" noun="SIM cards" columns={["number", "carrier", "iccid", "deviceId"]} requiredColumn="number" sample="08031234567,MTN,," onClose={() => setImporting(false)} onImported={() => setRevision((value) => value + 1)} importRows={async (rows) => {
      let created = 0; const failed: { row: number; imei: string; message: string }[] = [];
      for (let i = 0; i < rows.length; i++) { const row = rows[i]; try { await geoRequest(row.deviceId ? `/api/sim-inventory/device/${encodeURIComponent(row.deviceId)}` : "/api/sim-inventory", row.deviceId ? "PUT" : "POST", { number: row.number, carrier: row.carrier, iccid: row.iccid || null }); created++; } catch (failure) { failed.push({ row: i + 2, imei: row.number, message: (failure as Error).message }); } } return { created, failed };
    }} />}
  </>;
}
