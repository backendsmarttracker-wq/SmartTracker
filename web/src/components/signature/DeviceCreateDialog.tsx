"use client";
import { useState, type FormEvent } from "react";
import Modal from "./Modal";
import { geoRequest } from "./geo";
import styles from "./RecordDialogs.module.css";

export default function DeviceCreateDialog({ vehicle, onClose, onSaved }: { vehicle: boolean; onClose: () => void; onSaved: () => void }) {
  const [form, setForm] = useState({ name: "", imei: "", vehiclePlate: "", deviceType: "GPS Tracker", simCard: "", protocol: "gt06", model: "" });
  const [busy, setBusy] = useState(false), [error, setError] = useState("");
  async function save(event: FormEvent) {
    event.preventDefault(); if (busy) return;
    setBusy(true); setError("");
    try { await geoRequest("/api/devices", "POST", Object.fromEntries(Object.entries(form).map(([key, value]) => [key, value.trim()]))); onSaved(); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <Modal title={vehicle ? "Add vehicle" : "Add device"} size="md" busy={busy} onClose={onClose} className={styles.dialog}>
    <form className={styles.form} onSubmit={save}>
      <header className={styles.head}><h2>{vehicle ? "Add vehicle" : "Add device"}</h2></header>
      <div className="st-dialog-body"><p>The tracker and vehicle share one record. Use the tracker’s IMEI; add a plate to show it in Vehicles. The record is created in your account.</p>
        <div className={styles.grid}>
          <label className="st-field">Name<input className="st-input" required maxLength={120} value={form.name} disabled={busy} onChange={e => setForm({ ...form, name: e.target.value })} /></label>
          <label className="st-field">Licence plate<input className="st-input" required={vehicle} maxLength={40} value={form.vehiclePlate} disabled={busy} onChange={e => setForm({ ...form, vehiclePlate: e.target.value })} /></label>
        </div>
        <details open={!vehicle}><summary className="st-button">Device details · IMEI required</summary><div className={styles.grid}>
          <label className="st-field">Tracker IMEI<input className="st-input" required pattern="[0-9]{10,20}" inputMode="numeric" title="10 to 20 digits" value={form.imei} disabled={busy} onInvalid={e => { const details = e.currentTarget.closest("details"); if (details) details.open = true; }} onChange={e => setForm({ ...form, imei: e.target.value })} /></label>
          <label className="st-field">Protocol<select className="st-input" value={form.protocol} disabled={busy} onChange={e => setForm({ ...form, protocol: e.target.value })}><option value="gt06">GT06 / Concox · e.g. GT06N</option><option value="teltonika">Teltonika Codec 8 / 8E · e.g. FMB920, FMC130</option><option value="jt808">JT/T 808 · compatible dashcams</option><option value="jt1078">JT/T 1078 · compatible video devices</option><option value="mettax">MettaX · e.g. MC202P</option></select><small>Only supported protocol families are listed. Configure the tracker to use the matching server listener; selecting a protocol records its configuration.</small></label>
          <label className="st-field">Device type<select className="st-input" value={form.deviceType} disabled={busy} onChange={e => setForm({ ...form, deviceType: e.target.value })}>{["GPS Tracker", "Asset Tracker", "Dashcam", "Fuel Sensor"].map(type => <option key={type}>{type}</option>)}</select></label>
          <label className="st-field">Device model<input className="st-input" list="supported-model-examples" maxLength={120} value={form.model} disabled={busy} placeholder="Choose an example or enter your model" onChange={e => setForm({ ...form, model: e.target.value })} /><datalist id="supported-model-examples">{(form.protocol === "gt06" ? ["GT06N"] : form.protocol === "teltonika" ? ["FMB920", "FMC130"] : form.protocol === "mettax" ? ["MC202P"] : []).map(model => <option key={model} value={model} />)}</datalist><small>Custom models must use the selected supported protocol.</small></label>
          <label className="st-field">SIM number<input className="st-input" maxLength={24} inputMode="tel" value={form.simCard} disabled={busy} onChange={e => setForm({ ...form, simCard: e.target.value })} /></label>
        </div></details>{error && <p className="st-error" role="alert">{error}</p>}</div>
      <footer className={styles.foot}><button type="button" className="st-button" disabled={busy} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : vehicle ? "Add vehicle" : "Add device"}</button></footer>
    </form>
  </Modal>;
}
