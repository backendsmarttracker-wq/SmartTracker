"use client";
import { useEffect, useMemo, useState, type FormEvent } from "react";
import { FiX } from "react-icons/fi";
import Link from "next/link";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import SearchableSelect, { EditableSelect } from "./SearchableSelect";
import { useWorkspace } from "./WorkspaceContext";
import { geoRequest } from "./geo";
import styles from "./RegistrationForms.module.css";
type Pack = { id: string; plan: string; planName: string; available: number; revoked: boolean; durationDays: number };
const licenceCategories = [
  { value: "BASIC_AI", label: "Basic + AI" },
  { value: "VIDEO_AI", label: "Video + AI" },
  { value: "ADVANCED_AI", label: "Advanced + AI" },
];
type Hardware = { name: string; model: string; protocol: string; port: number };
export const standard: Hardware[] = [
  { name: "Teltonika FMB130", model: "FMB130", protocol: "teltonika", port: 5027 },
  { name: "Teltonika FMC130", model: "FMC130", protocol: "teltonika", port: 5027 },
  { name: "Teltonika FMB920", model: "FMB920", protocol: "teltonika", port: 5027 },
  { name: "Concox GT06N", model: "GT06N", protocol: "gt06", port: 5023 },
  { name: "Queclink GV300", model: "GV300", protocol: "gl200", port: 5004 },
  { name: "MettaX MC202P dashcam", model: "MC202P", protocol: "mettax", port: 5016 },
  { name: "JT808 / JT1078 video recorder", model: "JT808 recorder", protocol: "jt1078", port: 5019 },
  { name: "Howen recorder (confirmed JT808 firmware)", model: "Hero", protocol: "jt1078", port: 5019 },
  { name: "Streamax recorder (confirmed JT808 firmware)", model: "Streamax", protocol: "jt1078", port: 5019 },
  { name: "Jimi camera (confirmed JT808 firmware)", model: "JC400", protocol: "jt1078", port: 5019 },
];
export default function DeviceCreateDialog({ vehicle, onClose, onSaved }: { vehicle: boolean; onClose: () => void; onSaved: () => void }) {
  const { account, scope } = useWorkspace();
  const [form, setForm] = useState({ imei: "", plate: "", name: "", hardware: "", customModel: "", sim: "", operator: "MTN Nigeria", installDate: new Date().toISOString().slice(0,10), notes: "", accountId: scope?.length === 1 ? scope[0] : account.organisationId ?? "", licenceType: "", make: "", vehicleModel: "", owner: "", driver: "", driverContact: "", odometer: "", iccid: "", apn: "" });
  const [models, setModels] = useState<Hardware[]>(standard), [query, setQuery] = useState(""), [packs, setPacks] = useState<{ account: string; rows: Pack[]; error: string }>({ account: "", rows: [], error: "" });
  const [busy, setBusy] = useState(false), [error, setError] = useState(""), [catalogueError, setCatalogueError] = useState("");
  const [inventoryRevision, setInventoryRevision] = useState(0);
  const [gateway, setGateway] = useState<{ available: boolean; protocols: { id: string; port: number }[] } | null>(null);
  const set = (key: keyof typeof form, value: string) => setForm(current => ({ ...current, [key]: value }));
  useEffect(() => {
    const controller = new AbortController();
    fetch("/api/devices/models", { signal: controller.signal, cache: "no-store" }).then(async response => { if (!response.ok) throw Error("The full model catalogue is unavailable. Common models and Other remain available."); return response.json(); }).then(rows => { if (!controller.signal.aborted && Array.isArray(rows)) setModels([...standard, ...rows.filter((row: Hardware) => !standard.some(item => item.name === row.name))]); }).catch(cause => { if (!controller.signal.aborted) setCatalogueError(cause.message); });
    fetch("/api/devices/gateway-protocols", { signal: controller.signal, cache: "no-store" }).then(response => response.ok ? response.json() : null).then(body => { if (!controller.signal.aborted) setGateway(body); }).catch(() => {});
    return () => controller.abort();
  }, []);
  useEffect(() => {
    if (!form.accountId) return;
    const controller = new AbortController();
    async function loadInventory() {
      const rows: Pack[] = [];
      for (let page = 0; ; page++) {
        const response = await fetch(`/api/licences?organisationId=${encodeURIComponent(form.accountId)}&size=100&page=${page}`, { signal: controller.signal, cache: "no-store" });
        const body = await response.json();
        if (!response.ok) throw Error(body.message ?? "Licence inventory unavailable");
        rows.push(...(body.content ?? []).filter((pack: Pack) => !pack.revoked && pack.available > 0));
        if (body.last !== false) break;
      }
      if (!controller.signal.aborted) setPacks({ account: form.accountId, rows, error: "" });
    }
    loadInventory().catch(cause => { if (!controller.signal.aborted) setPacks({ account: form.accountId, rows: [], error: cause.message }); });
    return () => controller.abort();
  }, [form.accountId, inventoryRevision]);
  const chosen = models.find(row => row.name === form.hardware);
  const options = useMemo(() => {
    const found = models.filter(row => row.name.toLowerCase().includes(query.toLowerCase())).slice(0,80);
    if (chosen && !found.some(row => row.name === chosen.name)) found.unshift(chosen);
    return [...found.map(row => ({ value: row.name, label: row.name })), { value: "other", label: "Other device type" }];
  }, [models, query, chosen]);
  const available = packs.account === form.accountId ? packs.rows : [], pack = available.find(row => row.plan === form.licenceType);
  const category = licenceCategories.find(row => row.value === form.licenceType);
  const inventoryReady = !!form.accountId && packs.account === form.accountId;
  const port = chosen ? chosen.protocol === "jt1078" && chosen.port === 5019 ? 5019 : gateway?.available ? gateway.protocols.find(row => row.id === chosen.protocol)?.port : chosen.port : null;
  async function save(event: FormEvent) {
    event.preventDefault(); if (busy) return;
    if (!chosen && form.hardware !== "other") { setError("Choose a device type."); return; }
    if (!category) { setError("Choose a licence category."); return; }
    if (!form.accountId) { setError("Choose the account that will own this device."); return; }
    if (!pack) { setError(packs.error || (inventoryReady ? `This account has no available ${category.label} licences. Add or delegate matching inventory before registering this device.` : "Licence inventory is still loading. Please try again shortly.")); return; }
    setBusy(true); setError("");
    try {
      await geoRequest("/api/devices", "POST", {
        name: form.name.trim() || form.plate.trim() || `${chosen?.model ?? form.customModel.trim()} · ${form.imei.trim()}`.slice(0, 120),
        imei: form.imei.trim(), vehiclePlate: form.plate.trim() || null, model: chosen?.model ?? form.customModel.trim(),
        protocol: chosen?.protocol ?? null, deviceType: ["mettax","jt1078"].includes(chosen?.protocol ?? "") ? "Dashcam" : "GPS Tracker",
        organisationId: form.accountId, licencePackId: pack.id, simCard: form.sim.trim(), mobileCarrier: form.operator,
        simIccid: form.iccid || null, simApn: form.apn || null, notes: form.notes.trim(), odometerKm: form.odometer ? Number(form.odometer) : null,
        registrationDetails: { vehicleMake: form.make || null, vehicleModel: form.vehicleModel || null, vehicleOwner: form.owner || null, driverName: form.driver || null, driverContact: form.driverContact || null, installDate: form.installDate || null },
      }); onSaved();
    } catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  return <Modal title={vehicle ? "Add vehicle" : "Add device"} busy={busy} onClose={onClose} className={styles.shell}><form onSubmit={save}>
    <header><div><h2>{vehicle ? "Add vehicle" : "Add device"}</h2><p>{vehicle ? "Vehicle and linked tracker" : "Tracker and vehicle details"}</p></div><button type="button" className="st-icon-button" disabled={busy} aria-label="Close" onClick={onClose}><FiX /></button></header>
    <div className={styles.body}>
      {error && <p className="st-error" role="alert">{error}</p>}
      {account.roles.some(role => ["SUPER_ADMIN","PLATFORM_ADMIN"].includes(role)) && <AccountPicker compact endpoint="/api/accounts" label="Account" required value={form.accountId} disabled={busy} onChange={value => set("accountId", value)} />}
      <section className={styles.section}><div className={styles.grid}>
        <label>{vehicle ? "Licence plate *" : "Vehicle / licence plate"}<input required={vehicle} maxLength={40} value={form.plate} disabled={busy} onChange={event => set("plate", event.target.value)} placeholder="e.g. ABC 123 XY" /></label>
        {vehicle && <label>Vehicle name<input maxLength={120} value={form.name} disabled={busy} onChange={event => set("name", event.target.value)} placeholder="Optional; defaults to licence plate" /></label>}
        <div><span>Device type *</span><SearchableSelect label="Device type" required value={form.hardware} disabled={busy} options={options} onSearch={setQuery} onChange={value => set("hardware",value)} placeholder="Search device types or models…" /></div>
        <label>{["jt808","jt1078","mettax"].includes(chosen?.protocol ?? "") ? "Terminal ID *" : "Device IMEI *"}<input required inputMode="numeric" pattern="[0-9]{10,20}" title="10 to 20 digits" value={form.imei} disabled={busy} onChange={event => set("imei", event.target.value.replace(/\D/g,""))} /></label>
        {form.hardware === "other" && <label>Custom device type<input required maxLength={128} value={form.customModel} disabled={busy} onChange={event => set("customModel",event.target.value)} /></label>}
        <div className={`${styles.wide} ${styles.section}`}><span>Licence type *</span><SearchableSelect label="Licence type" required value={form.licenceType} disabled={busy} placeholder="Choose a licence category…" options={licenceCategories} onChange={value => set("licenceType", value)} /><small>{pack ? `${pack.available} available · ${pack.durationDays} days from assignment.` : !form.accountId ? "Choose a category. Availability is checked when an account is selected." : !inventoryReady ? "Checking account inventory…" : packs.error || (category ? `No available ${category.label} licences in this account.` : "Choose the licence category for this vehicle or device.")} Fuel and CAN require Advanced + AI.</small>{form.accountId && <div className="st-table-tools"><Link href="/app/settings/licences" target="_blank" rel="noopener">Manage licence inventory</Link><button type="button" className="st-button st-small" disabled={busy} onClick={() => { setPacks({ account: "", rows: [], error: "" }); setInventoryRevision(value => value + 1); }}>Refresh licences</button></div>}</div>
      </div>
      {chosen && <small>{port ? `Tracking server: gps.smarttracker.cloud · port ${port}.` : "The operator must enable this model’s protocol listener before the tracker can connect."} The connection settings are derived from the selected device type.</small>}
      {catalogueError && <small role="status">{catalogueError}</small>}
      </section>
      <section className={styles.section}><div className={styles.grid}>
        <EditableSelect label="SIM operator" value={form.operator} disabled={busy} options={["MTN Nigeria","Airtel Nigeria","Glo","9mobile"]} onChange={value => set("operator",value)} />
        <label>SIM number<input type="tel" maxLength={24} value={form.sim} disabled={busy} onChange={event => set("sim",event.target.value)} placeholder="+234…" /></label>
        <label>Install date<input type="date" value={form.installDate} disabled={busy} onChange={event => set("installDate",event.target.value)} /></label>
      </div><label>Notes<textarea rows={2} maxLength={1000} value={form.notes} disabled={busy} onChange={event => set("notes",event.target.value)} /></label></section>
      <details className={styles.section}><summary>More vehicle & installation details</summary><div className={styles.grid}>
        {([['make','Vehicle make'],['vehicleModel','Vehicle model'],['owner','Owner'],['driver','Driver'],['driverContact','Driver contact'],['iccid','SIM ICCID'],['apn','APN']] as const).map(([key,label]) => <label key={key}>{label}<input maxLength={key === 'iccid' ? 24 : 120} value={form[key]} disabled={busy} onChange={event => set(key,event.target.value)} /></label>)}
        <label>Odometer (km)<input type="number" min="0" max="10000000" step="0.001" value={form.odometer} disabled={busy} onChange={event => set("odometer",event.target.value)} /></label>
      </div></details>
    </div><footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : vehicle ? "Add vehicle" : "Register device"}</button></footer>
  </form></Modal>;
}
