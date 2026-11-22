"use client";
import { useMemo, useState } from "react";
import { FiUpload } from "react-icons/fi";
import DataTable, { type Column } from "./DataTable";
import ContactDialog, { type Contact } from "./ContactDialog";
import ImportDialog from "./ImportDialog";
import { useConfirm } from "./ConfirmDialog";
import { useWorkspace } from "./WorkspaceContext";
import type { DataRow } from "./data";

const IMPORT_COLUMNS = ["name", "email", "company", "jobTitle", "phone"];

/** The account's report contacts: people outside the platform who receive scheduled reports. */
export default function ReportContacts({ area, canWrite, chooseAccount, adding, onAddingChange }: { area: string; canWrite: boolean; chooseAccount: boolean; adding: boolean; onAddingChange: (open: boolean) => void }) {
  const { scope } = useWorkspace();
  const [editing, setEditing] = useState<Contact | null>(null), [importing, setImporting] = useState(false), [revision, setRevision] = useState(0), [notice, setNotice] = useState(""), [error, setError] = useState("");
  const [askConfirm, confirmDialog] = useConfirm();
  const endpoint = `/api/report-schedules/contacts?area=${area}`;
  // People who manage several accounts import into the one account selected in the workspace account picker.
  const importAccount = chooseAccount ? (scope?.length === 1 ? scope[0] : null) : undefined;
  const columns: Column[] = useMemo(() => [
    { key: "name", label: "Name" }, { key: "email", label: "Email" }, { key: "company", label: "Company" },
    { key: "jobTitle", label: "Role" }, { key: "phone", label: "Phone" }, { key: "organisationName", label: "Account", sortable: false },
  ], []);
  async function remove(row: DataRow) {
    if (!(await askConfirm({ title: "Delete contact", message: `Delete “${row.name}”? Schedules keep any address already added to them.`, confirmLabel: "Delete contact" }))) return;
    setError("");
    try {
      const response = await fetch(`/api/report-schedules/contacts/${encodeURIComponent(String(row.id))}?area=${area}`, { method: "DELETE" });
      if (!response.ok) { const body = await response.json().catch(() => null); throw Error(body?.message ?? "The contact could not be deleted."); }
      setNotice("Contact deleted."); setRevision((value) => value + 1);
    } catch (cause) { setError(cause instanceof Error ? cause.message : "The contact could not be deleted."); }
  }
  async function importRows(rows: Record<string, string>[]) {
    const response = await fetch(`/api/report-schedules/contacts/import?area=${area}`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ organisationId: importAccount ?? null, rows: rows.map((row) => Object.fromEntries(IMPORT_COLUMNS.map((key) => [key, row[key] ?? (key === "jobTitle" ? row.role ?? "" : "")]))) }) });
    const body = await response.json().catch(() => null) as { created?: number; updated?: number; failed?: { row: number; email: string; message: string }[]; message?: string } | null;
    if (!response.ok || !body) throw Error(body?.message ?? "The import could not be completed.");
    if (body.updated) setNotice(`${body.updated} existing contact${body.updated === 1 ? " was" : "s were"} updated.`);
    return { created: (body.created ?? 0) + (body.updated ?? 0), failed: (body.failed ?? []).map((failure) => ({ row: failure.row, imei: failure.email, message: failure.message })) };
  }
  const saved = (message: string) => { onAddingChange(false); setEditing(null); setNotice(message); setRevision((value) => value + 1); };
  return <>
    {confirmDialog}
    {error && <p role="alert" className="st-error">{error}</p>}
    {notice && <p role="status" className="st-muted" style={{ fontSize: 13, margin: "0 0 12px" }}>{notice}</p>}
    <DataTable id={`${area}-report-contacts`} endpoint={endpoint} columns={columns} serverPaged refreshKey={revision}
      actions={canWrite ? <button className="st-button" disabled={importAccount === null} title={importAccount === null ? "Select one account in the account picker to import contacts into it" : undefined} onClick={() => setImporting(true)}><FiUpload />Import</button> : undefined}
      onEdit={canWrite ? (row) => setEditing(row as unknown as Contact) : undefined} onDelete={canWrite ? (row) => void remove(row) : undefined} />
    {(adding || editing) && <ContactDialog area={area} contact={editing} chooseAccount={chooseAccount} defaultAccount={scope?.length === 1 ? scope[0] : null}
      onClose={() => { onAddingChange(false); setEditing(null); }} onSaved={() => saved(editing ? "Contact updated." : "Contact added.")} />}
    {importing && <ImportDialog title="Import contacts" noun="contacts" columns={IMPORT_COLUMNS} requiredColumn="email" sample="Fiona Wanjiku,fiona@example.com,Partner Logistics,Finance controller,+254 700 000000"
      importRows={importRows} onClose={() => setImporting(false)} onImported={() => setRevision((value) => value + 1)} />}
  </>;
}
