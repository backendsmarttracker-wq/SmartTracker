"use client";
import { useState } from "react";
import ConfirmDialog from "./ConfirmDialog";
import { geoRequest } from "./geo";
import { type DataRow } from "./data";
import { standard } from "./DeviceCreateDialog";

/** Fits a different tracker to the same vehicle; history, licence, groups, rules and reports stay with the vehicle. */
export default function ReplaceTrackerDialog({ row, onClose, onSaved }: { row: DataRow | null; onClose: () => void; onSaved: () => void }) {
  const [imei, setImei] = useState(""), [hardware, setHardware] = useState(""), [busy, setBusy] = useState(false), [error, setError] = useState("");
  const name = row ? String(row.vehiclePlate || row.name || "this vehicle") : "";
  function close() { setImei(""); setHardware(""); setError(""); onClose(); }
  async function save() {
    if (!row || busy) return;
    if (!/^\d{10,20}$/.test(imei)) { setError("Enter the new tracker's IMEI: 10 to 20 digits."); return; }
    setBusy(true); setError("");
    const chosen = standard.find((item) => item.name === hardware);
    try { await geoRequest(`/api/devices/${encodeURIComponent(String(row.id))}/replace-tracker`, "POST", { imei, model: chosen?.model ?? null, protocol: chosen?.protocol ?? null }); setImei(""); setHardware(""); onSaved(); }
    catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  return <ConfirmDialog open={!!row} title="Replace tracker" confirmLabel="Replace tracker" busyLabel="Replacing…" busy={busy} error={error} onConfirm={() => void save()} onClose={close}
    message={`Fit a new tracker to ${name}. Its trips, alerts, fuel history, licence, groups and alert rules stay with the vehicle. The old tracker (${String(row?.imei ?? "")}) stops reporting here and can be registered on another vehicle.`}>
    <label>New tracker IMEI *<input required inputMode="numeric" pattern="[0-9]{10,20}" title="10 to 20 digits" value={imei} disabled={busy} onChange={(event) => setImei(event.target.value.replace(/\D/g, ""))} /></label>
    <label>Device type<select value={hardware} disabled={busy} onChange={(event) => setHardware(event.target.value)}><option value="">Same as the current tracker</option>{standard.map((item) => <option key={item.name} value={item.name}>{item.name}</option>)}</select></label>
    <small>Set the new tracker to the same server address and port. The odometer reading carries over once the new tracker reports.</small>
  </ConfirmDialog>;
}
