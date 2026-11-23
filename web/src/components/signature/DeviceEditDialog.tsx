"use client";
import { useState, type FormEvent } from "react";
import { FiX } from "react-icons/fi";
import Modal from "./Modal";
import { OBJECT_ICON_OPTIONS } from "@/lib/objectIcons";
import { cleanCarrier, cleanSim } from "@/lib/simText";
import type { DataRow } from "./data";
import styles from "./RecordDialogs.module.css";
import registration from "./RegistrationForms.module.css";

const CARRIERS = ["MTN Nigeria", "Airtel Nigeria", "Glo", "9mobile", "Other"];

/** Edit a vehicle/device: name, plate, SIM number, carrier, map icon and notes. IMEI and device type are read-only. */
export default function DeviceEditDialog({ row, onClose, onSaved }: { row: DataRow; onClose: () => void; onSaved: () => void }) {
  const text = (value: unknown) => (value == null ? "" : String(value));
  const [form, setForm] = useState({
    name: text(row.name),
    vehiclePlate: text(row.vehiclePlate),
    simNumber: cleanSim(text(row.simNumber ?? row.simCard)),
    mobileCarrier: cleanCarrier(text(row.mobileCarrier)),
    objectIcon: text(row.objectIcon) || "car",
    notes: text(row.notes),
  });
  const [busy, setBusy] = useState(false);
  const [odometerKm, setOdometerKm] = useState("");
  const initialDetails = row.registrationDetails && typeof row.registrationDetails === "object" ? row.registrationDetails as Record<string,string> : {};
  const [details,setDetails]=useState(initialDetails);
  const [protocol,setProtocol]=useState(String(row.protocol??""));
  const [error, setError] = useState("");
  const set = (key: keyof typeof form) => (value: string) => setForm((current) => ({ ...current, [key]: value }));

  async function save(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    if (!form.name.trim()) { setError("Name is required."); return; }
    setBusy(true);
    setError("");
    try {
      const response = await fetch(`/api/devices/${encodeURIComponent(String(row.id))}`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        // Device rows carry the stored notes, so the box always shows and saves the real value (empty clears it).
        body: JSON.stringify({ ...form, name: form.name.trim(), registrationDetails:Object.fromEntries(Object.entries(details).map(([key,value])=>[key,value||null])), ...(protocol?{protocol}:{}), ...(odometerKm !== "" ? { odometerKm: Number(odometerKm) } : {}) }),
      });
      const body = await response.json().catch(() => null) as { message?: string; details?: Record<string, string> } | null;
      if (!response.ok) {
        const details = body?.details ? Object.values(body.details).join(" ") : "";
        setError(details || body?.message || "The changes could not be saved.");
        return;
      }
      onSaved();
    } catch {
      setError("The changes could not be saved. Check your connection.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={`Edit ${form.name || "vehicle"}`} size="md" busy={busy} onClose={onClose} className={registration.shell}>
      <form onSubmit={save} className={styles.form}>
        <header className={styles.head}>
          <div className={styles.titles}>
            <h2>Edit vehicle</h2>
            <p><span>IMEI {text(row.imei) || "—"} · {text(row.deviceType) || "Device"}</span></p>
          </div>
          <button type="button" className="st-icon-button" aria-label="Close" onClick={onClose} disabled={busy}><FiX /></button>
        </header>
        <div className="st-dialog-body">
          {error && <p className="st-error" role="alert">{error}</p>}
          <section className={styles.section}>
            <h3>Vehicle</h3>
            <div className={styles.grid}>
              <label className="st-field"><span>Name *</span><input className="st-input" value={form.name} maxLength={120} required onChange={(e) => set("name")(e.target.value)} disabled={busy} /></label>
              <label className="st-field"><span>Licence plate</span><input className="st-input" value={form.vehiclePlate} maxLength={40} onChange={(e) => set("vehiclePlate")(e.target.value)} disabled={busy} /></label>
              <label className="st-field"><span>Map icon</span>
                <select className="st-input" value={form.objectIcon} onChange={(e) => set("objectIcon")(e.target.value)} disabled={busy}>
                  {OBJECT_ICON_OPTIONS.map((option) => <option key={option.key} value={option.key}>{option.label}</option>)}
                </select>
              </label>
            </div>
          </section>
          <section className={registration.section}><h3>Vehicle & installation</h3><div className={registration.grid}>{[["vehicleMake","Make"],["vehicleModel","Model"],["vehicleOwner","Owner"],["driverName","Driver"],["driverContact","Driver contact"],["insuranceExpiry","Insurance expiry"],["installDate","Installation date"]].map(([key,label])=><label key={key}>{label}<input type={key.endsWith("Expiry")||key.endsWith("Date")?"date":"text"} maxLength={key==="driverContact"?40:80} value={details[key]??""} disabled={busy} onChange={e=>setDetails(current=>({...current,[key]:e.target.value}))}/></label>)}</div><label>Protocol<select value={protocol} disabled={busy} onChange={e=>setProtocol(e.target.value)}><option value="">Keep current</option><option value="gt06">GT06 / Concox</option><option value="teltonika">Teltonika Codec 8 / 8E</option><option value="jt808">JT/T 808</option><option value="jt1078">JT/T 1078 video</option><option value="mettax">MettaX</option></select></label></section>
          <section className={styles.section}>
            <h3>SIM card</h3>
            <div className={styles.grid}>
              <label className="st-field"><span>SIM number</span><input className="st-input" value={form.simNumber} maxLength={30} inputMode="tel" placeholder="e.g. 0803 123 4567" onChange={(e) => set("simNumber")(e.target.value)} disabled={busy} /></label>
              <label className="st-field"><span>Carrier</span>
                <input className="st-input" list="st-carriers" value={form.mobileCarrier} maxLength={40} onChange={(e) => set("mobileCarrier")(e.target.value)} disabled={busy} />
                <datalist id="st-carriers">{CARRIERS.map((carrier) => <option key={carrier} value={carrier} />)}</datalist>
              </label>
            </div>
          </section>
          <label className="st-field"><span>Calibrate odometer (km)</span><input className="st-input" type="number" min="0" max="10000000" step="0.001" placeholder="Leave blank to keep current reading" value={odometerKm} disabled={busy} onChange={e => setOdometerKm(e.target.value)} /><small>Enter the dashboard mileage. Requires a tracker odometer reading. Future live readings include this correction; recorded history is preserved.</small></label>
          <label className="st-field"><span>Notes</span><textarea className="st-input" rows={3} value={form.notes} maxLength={1000} onChange={(e) => set("notes")(e.target.value)} disabled={busy} /></label>
        </div>
        <footer className={styles.foot}>
          <div className={styles.footLeft} />
          <div className={styles.footRight}>
            <button type="button" className="st-button" onClick={onClose} disabled={busy}>Cancel</button>
            <button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save changes"}</button>
          </div>
        </footer>
      </form>
    </Modal>
  );
}
