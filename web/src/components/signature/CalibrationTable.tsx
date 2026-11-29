"use client";
import { useId, useState } from "react";
import { parseCalibration } from "@/lib/calibration";
import styles from "./CalibrationTable.module.css";

export default function CalibrationTable({ value, onChange, disabled = false, capacity, range }: {
  value: string; onChange: (value: string) => void; disabled?: boolean; capacity?: number; range?: number;
}) {
  const id = useId(), [error, setError] = useState("");
  const rows = value ? value.split(/\r?\n/).map(line => line.split(/[,;\t]/)) : [["", ""], ["", ""]];
  function update(next: string[][]) { onChange(next.map(row => row.join(",")).join("\n")); setError(""); }
  let validation = "";
  try { parseCalibration(value, capacity, range); } catch (cause) { validation = (cause as Error).message; }
  return <div className={styles.editor} role="group" aria-label="Calibration table">
    <table><thead><tr><th>Raw value</th><th>Litres</th><th><span className="sr-only">Actions</span></th></tr></thead><tbody>{rows.map((row, index) => <tr key={index}>
      {[0, 1].map(column => <td key={column}><input type="number" step="any" min="0" required disabled={disabled} aria-label={`${column ? "Litres" : "Raw value"}, row ${index + 1}`} value={row[column] ?? ""} onChange={event => update(rows.map((current, at) => at === index ? column ? [current[0], event.target.value] : [event.target.value, current[1] ?? ""] : current))} /></td>)}
      <td><button type="button" className="st-button st-small" disabled={disabled || rows.length <= 2} aria-label={`Remove calibration row ${index + 1}`} onClick={() => update(rows.filter((_, at) => at !== index))}>Remove</button></td>
    </tr>)}</tbody></table>
    <div className={styles.actions}><button type="button" className="st-button st-small" disabled={disabled || rows.length >= 256} onClick={() => update([...rows, ["", ""]])}>Add point</button><label htmlFor={id} className="st-button st-small">Import CSV</label><input id={id} className="sr-only" type="file" accept=".csv,.txt,text/csv" disabled={disabled} onChange={async event => { const file = event.target.files?.[0]; event.target.value = ""; if (!file) return; if (file.size > 100000) { setError("Choose a CSV smaller than 100 KB."); return; } try { const points = parseCalibration(await file.text(), capacity, range); onChange(points.map(row => row.join(",")).join("\n")); setError(""); } catch (cause) { setError((cause as Error).message); } }} /></div>
    <small>Use 2–256 measured points. Raw values must increase; litres must not decrease. CSV columns: raw, litres.</small>
    {(error || value && validation) && <p className="st-error" role="alert">{error || validation}</p>}
    <input className="sr-only" aria-label="Calibration validation" tabIndex={-1} value={validation ? "" : "valid"} required disabled={disabled} onChange={() => {}} onInvalid={event => { event.preventDefault(); setError(validation); }} />
  </div>;
}
