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
import { PLATFORM_ACCOUNT_ID } from "@/lib/platformAccount";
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
const NATIVE_PORTS: Record<string, number> = { gt06: 5023, teltonika: 5027, jt1078: 5019, mettax: 5016 };
export default function DeviceCreateDialog({ vehicle, onClose, onSaved }: { vehicle: boolean; onClose: () => void; onSaved: () => void }) {
  const { account, scope } = useWorkspace();
  const [form, setForm] = useState({ imei: "", plate: "", name: "", hardware: "", customModel: "", sim: "", operator: "MTN Nigeria", installDate: new Date().toISOString().slice(0,10), notes: "", accountId: scope?.length === 1 && scope[0] !== (account.organisationId ?? PLATFORM_ACCOUNT_ID) ? scope[0] : "", accountName: "", licenceType: "", make: "", vehicleModel: "", owner: "", driver: "", driverContact: "", odometer: "", iccid: "", apn: "" });
  const [models, setModels] = useState<Hardware[]>(standard), [query, setQuery] = useState(""), [inventory, setInventory] = useState<Record<string, { rows: Pack[]; error: string }>>({});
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
  // The registering user's own account: the platform fleet for platform administrators.
  const ownAccount = account.organisationId ?? PLATFORM_ACCOUNT_ID;
  const targetAccount = form.accountId || ownAccount;
  useEffect(() => {
    const controller = new AbortController();
    async function loadInventory(accountId: string) {
      const rows: Pack[] = [];
      for (let page = 0; ; page++) {
        const response = await fetch(`/api/licences?organisationId=${encodeURIComponent(accountId)}&size=100&page=${page}`, { signal: controller.signal, cache: "no-store" });
        const body = await response.json();
        if (!response.ok) throw Error(body.message ?? "Licence inventory unavailable");
        rows.push(...(body.content ?? []).filter((pack: Pack) => !pack.revoked && pack.available > 0));
        if (body.last !== false) break;
      }
      return rows;
    }
    for (const accountId of new Set([targetAccount, ownAccount])) {
      loadInventory(accountId)
        .then(rows => { if (!controller.signal.aborted) setInventory(current => ({ ...current, [accountId]: { rows, error: "" } })); })
        .catch(cause => { if (!controller.signal.aborted) setInventory(current => ({ ...current, [accountId]: { rows: [], error: (cause as Error).message } })); });
    }
    return () => controller.abort();
  }, [targetAccount, ownAccount, inventoryRevision]);
  const chosen = models.find(row => row.name === form.hardware);
  const options = useMemo(() => {
    const seen = new Set<string>();
    const found = models.filter(row => { const key = row.name.trim().toLowerCase(); if (seen.has(key)) return false; seen.add(key); return true; }).filter(row => row.name.toLowerCase().includes(query.toLowerCase())).slice(0,80);
    if (chosen && !found.some(row => row.name === chosen.name)) found.unshift(chosen);
    return [...found.map(row => ({ value: row.name, label: row.name })), { value: "other", label: "Other device type" }];
  }, [models, query, chosen]);
  const category = licenceCategories.find(row => row.value === form.licenceType);
  const inventoryReady = !!inventory[targetAccount] && !!inventory[ownAccount];
  const inventoryError = inventory[targetAccount]?.error || inventory[ownAccount]?.error || "";
  const targetPack = inventory[targetAccount]?.rows.find(row => row.plan === form.licenceType);
  const ownPack = inventory[ownAccount]?.rows.find(row => row.plan === form.licenceType);
  const otherAccount = !!form.accountId && form.accountId !== ownAccount;
  // Registration rule: the chosen account's own seat makes it the owner (primary); without one, the registering
  // account owns the vehicle and pays the seat, and the chosen account sees it (secondary).
  const plan = !category ? null
    : targetPack ? { organisationId: targetAccount, pack: targetPack, secondary: null as string | null }
    : otherAccount && ownPack ? { organisationId: ownAccount, pack: ownPack, secondary: form.accountId }
    : null;
  const chosenName = form.accountName || "the selected account";
  // GT06, Teltonika and video recorders use native listeners; other models are served by the tracking gateway.
  const port = chosen ? NATIVE_PORTS[chosen.protocol] ?? (gateway?.available ? gateway.protocols.find(row => row.id === chosen.protocol)?.port ?? null : null) : null;
  async function save(event: FormEvent) {
    event.preventDefault(); if (busy) return;
    if (!chosen && form.hardware !== "other") { setError("Choose a device type."); return; }
    if (!category) { setError("Choose a licence category."); return; }
    if (!plan) { setError(inventoryError || (inventoryReady ? `No free ${category.label} seat in ${otherAccount ? `${chosenName} or your own account` : "your account"}. Create or delegate seats under Licences first.` : "Licence inventory is still loading. Please try again shortly.")); return; }
    setBusy(true); setError("");
    try {
      await geoRequest("/api/devices", "POST", {
        name: form.name.trim() || form.plate.trim() || `${chosen?.model ?? form.customModel.trim()} · ${form.imei.trim()}`.slice(0, 120),
        imei: form.imei.trim(), vehiclePlate: form.plate.trim() || null, model: chosen?.model ?? form.customModel.trim(),
        protocol: chosen?.protocol ?? null, deviceType: ["mettax","jt1078"].includes(chosen?.protocol ?? "") ? "Dashcam" : "GPS Tracker",
        organisationId: plan.organisationId, licencePackId: plan.pack.id, secondaryAccountId: plan.secondary, simCard: form.sim.trim(), mobileCarrier: form.operator,
        simIccid: form.iccid || null, simApn: form.apn || null, notes: form.notes.trim(), odometerKm: form.odometer ? Number(form.odometer) : null,
        registrationDetails: { vehicleMake: form.make || null, vehicleModel: form.vehicleModel || null, vehicleOwner: form.owner || null, driverName: form.driver || null, driverContact: form.driverContact || null, installDate: form.installDate || null },
      }); onSaved();
    } catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  return <Modal title={vehicle ? "Add vehicle" : "Add device"} busy={busy} onClose={onClose} className={styles.shell}><form onSubmit={save}>
    <header><div><h2>{vehicle ? "Add vehicle" : "Add device"}</h2><p>{vehicle ? "Vehicle and linked tracker" : "Tracker and vehicle details"}</p></div><button type="button" className="st-icon-button" disabled={busy} aria-label="Close" onClick={onClose}><FiX /></button></header>
    <div className={styles.body}>
      {error && <p className="st-error" role="alert">{error}</p>}
      {account.roles.some(role => ["SUPER_ADMIN","PLATFORM_SUPER_ADMIN","PLATFORM_ADMIN","ADMIN","TENANT_ADMIN"].includes(role)) && <div className={styles.field}><span>Account</span><AccountPicker compact endpoint="/api/accounts" label="Account" emptyLabel={account.organisationId ? "My account (default)" : "SmartTracker platform account (default)"} value={form.accountId} disabled={busy} onChange={(value, name) => setForm(current => ({ ...current, accountId: value === ownAccount ? "" : value, accountName: name ?? "" }))} /><small>Leave empty to register in your own account. An account without a free seat of the chosen plan gets the vehicle as a secondary (view) link.</small></div>}
      <section className={styles.section}><div className={styles.grid}>
        <div><span>Device type *</span><SearchableSelect label="Device type" required value={form.hardware} disabled={busy} options={options} onSearch={setQuery} onChange={value => set("hardware",value)} placeholder="Search device types or models…" /></div>
        <label>{["jt808","jt1078","mettax"].includes(chosen?.protocol ?? "") ? "Terminal ID *" : "Device IMEI *"}<input required inputMode="numeric" pattern="[0-9]{10,20}" title="10 to 20 digits" value={form.imei} disabled={busy} onChange={event => set("imei", event.target.value.replace(/\D/g,""))} /></label>
        <label>{vehicle ? "Licence plate *" : "Licence plate"}<input required={vehicle} maxLength={40} value={form.plate} disabled={busy} onChange={event => set("plate", event.target.value)} placeholder="e.g. ABC 123 XY" /></label>
        <label>Vehicle name<input maxLength={120} value={form.name} disabled={busy} onChange={event => set("name", event.target.value)} placeholder="Optional; defaults to the plate" /></label>
        {form.hardware === "other" && <label>Custom device type<input required maxLength={128} value={form.customModel} disabled={busy} onChange={event => set("customModel",event.target.value)} /></label>}
        <div className={`${styles.wide} ${styles.section}`}><span>Licence type *</span><SearchableSelect label="Licence type" required value={form.licenceType} disabled={busy} placeholder="Choose a licence category…" options={licenceCategories} onChange={value => set("licenceType", value)} /><small>{!category ? "Choose the plan for this vehicle." : !inventoryReady ? "Checking licence inventory…" : inventoryError || (!plan ? `No free ${category.label} seat in ${otherAccount ? `${chosenName} or your own account` : "your account"}.` : plan.secondary ? `${chosenName} has no free ${category.label} seat: your account owns the vehicle and uses its seat (${plan.pack.available} free), and ${chosenName} sees it as a secondary link.` : `${plan.pack.available} free ${category.label} seat${plan.pack.available === 1 ? "" : "s"} in ${otherAccount ? chosenName : "your account"} · ${plan.pack.durationDays} days from assignment.`)} Fuel and CAN require Advanced + AI.</small>{<div className="st-table-tools"><Link href="/app/settings/licences" target="_blank" rel="noopener">Manage licence inventory</Link><button type="button" className="st-button st-small" disabled={busy} onClick={() => { setInventory({}); setInventoryRevision(value => value + 1); }}>Refresh licences</button></div>}</div>
      </div>
      {chosen && <p className={styles.callout} role="note">{port ? <>Set the tracker to server <strong>gps.smarttracker.cloud</strong>, port <strong>{port}</strong>.</> : "This model’s protocol is not enabled on the Smart Tracker server yet. Contact support before installing it."}</p>}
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
