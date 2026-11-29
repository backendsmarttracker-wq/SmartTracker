"use client";
import { useState } from "react";
import { FiDownload, FiUpload, FiX } from "react-icons/fi";
import Modal from "./Modal";
import styles from "./RecordDialogs.module.css";

type Failure = { row: number; imei: string; message: string };
const COLUMNS = ["imei", "name", "vehiclePlate", "deviceType", "simNumber", "mobileCarrier", "licencePackId", "organisationId"];

/** Minimal CSV reader: comma separated, double-quoted fields with "" escapes, first row is the header. */
function parseCsv(text: string): Record<string, string>[] {
  const rows: string[][] = [];
  let field = "", row: string[] = [], quoted = false;
  for (let i = 0; i < text.length; i++) {
    const char = text[i];
    if (quoted) {
      if (char === '"' && text[i + 1] === '"') { field += '"'; i++; }
      else if (char === '"') quoted = false;
      else field += char;
    } else if (char === '"') quoted = true;
    else if (char === ",") { row.push(field); field = ""; }
    else if (char === "\n" || char === "\r") {
      if (char === "\r" && text[i + 1] === "\n") i++;
      row.push(field); field = "";
      if (row.some((cell) => cell.trim())) rows.push(row);
      row = [];
    } else field += char;
  }
  row.push(field);
  if (row.some((cell) => cell.trim())) rows.push(row);
  const [header, ...body] = rows;
  if (!header) return [];
  const keys = header.map((cell) => cell.trim().replace(/^﻿/, ""));
  return body.map((cells) => Object.fromEntries(keys.map((key, index) => [key, (cells[index] ?? "").trim()])));
}

/** Import vehicles/devices from a CSV file into the user's account, with a per-row report of rejections. */
export default function ImportDialog({ endpoint, onClose, onImported, title = "Import vehicles", noun = "vehicles", columns = COLUMNS, requiredColumn = "imei", sample = "357445100000001,Delivery van,KJA 123 AB,GPS Tracker,0803 123 4567,MTN Nigeria", importRows }: { endpoint?: string; onClose: () => void; onImported: () => void; title?: string; noun?: string; columns?: string[]; requiredColumn?: string; sample?: string; importRows?: (rows: Record<string, string>[]) => Promise<{ created: number; failed: Failure[] }> }) {
  const [rows, setRows] = useState<Record<string, string>[] | null>(null);
  const [fileName, setFileName] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [result, setResult] = useState<{ created: number; failed: Failure[] } | null>(null);

  function template() {
    const csv = `${columns.join(",")}\n${sample}\n`;
    const link = document.createElement("a");
    link.href = URL.createObjectURL(new Blob([csv], { type: "text/csv" }));
    link.download = `${noun}-import-template.csv`;
    link.click();
    URL.revokeObjectURL(link.href);
  }

  async function choose(file: File | undefined) {
    setError("");
    setResult(null);
    if (!file) return;
    if (file.size > 1_000_000) { setError("Choose a CSV file under 1 MB."); return; }
    const parsed = parseCsv(await file.text());
    if (!parsed.length) { setError("No rows found. Use the template's header row."); setRows(null); return; }
    if (!(requiredColumn in parsed[0])) { setError(`The file needs a ${requiredColumn} column. Download the template to see the columns.`); setRows(null); return; }
    if (parsed.length > 500) { setError("Import at most 500 rows at a time."); setRows(null); return; }
    setRows(parsed);
    setFileName(file.name);
  }

  async function upload() {
    if (!rows || busy) return;
    setBusy(true);
    setError("");
    try {
      if (importRows) {
        const report = await importRows(rows);
        setResult(report);
        if (report.created > 0) onImported();
        return;
      }
      const response = await fetch(endpoint!, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ rows: rows.map((row) => Object.fromEntries(columns.map((key) => [key, ["licencePackId", "organisationId"].includes(key) ? row[key] || null : row[key] ?? ""]))) }),
      });
      const body = await response.json().catch(() => null) as { created?: number; failed?: Failure[]; message?: string } | null;
      if (!response.ok || !body) { setError(body?.message ?? "The import could not be completed."); return; }
      setResult({ created: body.created ?? 0, failed: body.failed ?? [] });
      if ((body.created ?? 0) > 0) onImported();
    } catch {
      setError("The import could not be completed. Check your connection.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={title} size="md" busy={busy} onClose={onClose} className={styles.dialog}>
      <header className={styles.head}>
        <div className={styles.titles}>
          <h2>{title}</h2>
          <p><span>Add up to 500 {noun} from a CSV file. Each row is checked like a single add.</span></p>
        </div>
        <button className="st-icon-button" aria-label="Close import" onClick={onClose} disabled={busy}><FiX /></button>
      </header>
      <div className="st-dialog-body">
        {error && <p className="st-error" role="alert">{error}</p>}
        <div className={styles.importSteps}>
          <button type="button" className="st-button" onClick={template}><FiDownload aria-hidden="true" />Download template</button>
          <label className={`st-button ${styles.fileButton}`}>
            <FiUpload aria-hidden="true" />Choose CSV file
            <input type="file" accept=".csv,text/csv" onChange={(event) => void choose(event.target.files?.[0])} disabled={busy} />
          </label>
        </div>
        <p className={styles.hint}>Columns: <code>{columns.join(", ")}</code>. Required column: <code>{requiredColumn}</code>.</p>
        {endpoint === "/api/devices/import" && <p className={styles.hint}>Each row also requires an available <code>licencePackId</code> owned by the destination account. Set <code>organisationId</code> when importing for another account. Registration consumes one existing seat per device.</p>}
        {rows && !result && <p className={styles.ready}>{fileName}: {rows.length} row{rows.length === 1 ? "" : "s"} ready to import.</p>}
        {result && (
          <section className={styles.result} aria-live="polite">
            <p><strong>{result.created}</strong> imported{result.failed.length ? <>, <strong>{result.failed.length}</strong> not imported</> : ""}.</p>
            {result.failed.length > 0 && (
              <table className="st-table">
                <thead><tr><th>Row</th><th>Record</th><th>Reason</th></tr></thead>
                <tbody>{result.failed.map((failure) => <tr key={failure.row}><td>{failure.row}</td><td>{failure.imei || "—"}</td><td>{failure.message}</td></tr>)}</tbody>
              </table>
            )}
          </section>
        )}
      </div>
      <footer className={styles.foot}>
        <div className={styles.footLeft} />
        <div className={styles.footRight}>
          <button type="button" className="st-button" onClick={onClose} disabled={busy}>{result ? "Done" : "Cancel"}</button>
          {!result && <button type="button" className="st-button st-primary" disabled={!rows || busy} onClick={() => void upload()}>{busy ? "Importing…" : `Import${rows ? ` ${rows.length}` : ""}`}</button>}
        </div>
      </footer>
    </Modal>
  );
}
