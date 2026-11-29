"use client";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import DevicePicker from "./DevicePicker";
import PageHeader from "./PageHeader";
import GatewayConnectionPanel from "./GatewayConnectionPanel";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import { geoRequest } from "./geo";
import styles from "./FuelSetupWorkspace.module.css";
import CalibrationTable from "./CalibrationTable";
import { parseCalibration } from "@/lib/calibration";
type Source = { sensor_id: string; name: string; source_type: string; attribute_key: string; unit: string; scale: number; value_offset: number; tank_capacity_liters: number; calibration?: unknown; state: string; liters: number | null; percent: number | null; raw: number | null };
type Setup = { fuelEntitled: boolean; nextAction: string; sampleTime?: string; stale?: boolean; attributes: Record<string, unknown>; sources: Source[] };
const empty = { sensorId: "", name: "Main tank", sourceType: "CAN", attributeKey: "", unit: "percent", scale: "1", offset: "0", capacity: "", calibration: "" };
const states: Record<string,string> = { READY: "Ready", SIGNAL_MISSING: "Signal not reported", AMBIGUOUS_BLE_SIGNAL: "Ambiguous BLE reading — select the probe attribute", CALIBRATION_REQUIRED: "Calibration required", CAPACITY_REQUIRED: "Tank capacity required", OUTSIDE_CALIBRATION: "Outside calibrated range", INVALID_SIGNAL: "Invalid reading", ABOVE_CAPACITY: "Above tank capacity", INVALID_CALIBRATION: "Calibration needs correction" };
export default function FuelSetupWorkspace() {
  const { account, scope } = useWorkspace();
  return <Workspace key={JSON.stringify([account.id, account.moduleAccess, scope])} />;
}
function Workspace() {
  const { account } = useWorkspace(), canEdit = canManageDevices(account) && (account.roles.includes("SUPER_ADMIN") || account.moduleAccess?.fuel === "WRITE");
  const [device, setDevice] = useState(""), [data, setData] = useState<Setup | null>(null), [form, setForm] = useState(empty);
  const [busy, setBusy] = useState(false), [error, setError] = useState(""), [notice, setNotice] = useState(""), [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision(value => value + 1), []);
  useEffect(() => {
    if (!device) return;
    const controller = new AbortController();
    fetch(`/api/fuel/setup/${encodeURIComponent(device)}`, { signal: controller.signal, cache: "no-store" }).then(async response => { const body = await response.json(); if (!response.ok) throw Error(body.message ?? "Fuel setup could not be loaded"); return body; })
      .then(body => { if (!controller.signal.aborted) setData(body); }).catch(cause => { if (!controller.signal.aborted) setError(cause.message); });
    return () => controller.abort();
  }, [device, revision]);
  const set = (key: keyof typeof form, value: string) => setForm(current => ({ ...current, [key]: value }));
  async function save(event: FormEvent) {
    event.preventDefault(); if (busy || !device) return; setBusy(true); setError(""); setNotice("");
    try {
      const calibration = form.unit === "raw" && form.calibration.trim() ? parseCalibration(form.calibration, Number(form.capacity)).map(([level, liters]) => ({ level, liters })) : null;
      const result = await geoRequest(`/api/fuel/setup/${encodeURIComponent(device)}`, "PUT", { ...form, sensorId: form.sensorId || null, scale: Number(form.scale), offset: Number(form.offset), capacity: Number(form.capacity), calibration });
      setData(result as Setup); setForm(empty); setNotice("Fuel input saved. New readings will use this mapping.");
    } catch (cause) { setError(cause instanceof SyntaxError ? "Calibration must be a JSON array of raw/litre points." : (cause as Error).message); } finally { setBusy(false); }
  }
  const numeric = Object.entries(data?.attributes ?? {}).filter(([,value]) => typeof value === "number" && Number.isFinite(value));
  return <>
    <PageHeader page={pageById("sensors")!} onRefresh={refresh} />
    <div className={styles.workspace}>
      <section className="st-card st-card-body"><h2>Fuel inputs & CAN diagnostics</h2><p className="st-muted">Choose the vehicle tracker, verify its live inputs, then map each tank. CAN and OBD require compatible vehicle wiring and an adapter where needed.</p><DevicePicker value={device} kind="vehicles" module="fuel" label="Vehicle tracker" onChange={id => { setDevice(id); setData(null); setForm(empty); setError(""); setNotice(""); }} /></section>
      {error && <p role="alert" className="st-error">{error}</p>}{notice && <p role="status">{notice}</p>}
      {device && <GatewayConnectionPanel key={device} deviceId={device} canEdit={canEdit} onSaved={refresh} />}
      {data && !data.fuelEntitled && <section className="st-card st-card-body"><h3>Fuel & CAN licence required</h3><p>{data.nextAction}. A linked fuel input uses the owning tracker’s fuel entitlement.</p><Link className="st-button" href="/app/settings/licences">Open licence inventory</Link></section>}
      {data?.fuelEntitled && <>
        <section className="st-card st-card-body"><h3>Signal evidence</h3><p className="st-muted">{data.sampleTime ? `Captured ${new Date(data.sampleTime).toLocaleString()}${data.stale ? " · stale — verify connectivity before trusting these readings" : ""}` : "No gateway sensor sample has arrived yet."}</p>
          <div className={styles.signals}>{numeric.map(([key,value]) => <div key={key}><code>{key}</code><strong>{String(value)}</strong></div>)}</div>
          <p className="st-muted">Fuel level, cumulative fuel used, fuel rate, RPM and coolant temperature are different measurements. Only a tank-level attribute belongs in a fuel input. Attribute units depend on the tracker model and firmware.</p>
        </section>
        <section className="st-card st-card-body"><h3>Tank inputs</h3>{!data.sources.length && <p className="st-muted">No fuel input is configured. GPS-only trackers need fuel-capable hardware before readings can appear.</p>}
          {data.sources.map(source => <article className={styles.source} key={source.sensor_id}><div><strong>{source.name}</strong><p>{source.source_type} · <code>{source.attribute_key}</code> · {source.unit}</p><p>{states[source.state] ?? source.state}{data.stale ? " · stale sample" : ""}</p><small>{source.liters == null ? "Litres unavailable" : `${source.liters.toFixed(1)} L`}{source.percent == null ? "" : ` · ${source.percent.toFixed(1)}%`}</small></div>{canEdit && <button className="st-button" onClick={() => setForm({ sensorId: source.sensor_id, name: source.name, sourceType: source.source_type, attributeKey: source.attribute_key, unit: source.unit, scale: String(source.scale), offset: String(source.value_offset), capacity: String(source.tank_capacity_liters), calibration: Array.isArray(source.calibration) ? source.calibration.map((point: { level: number; liters: number }) => `${point.level},${point.liters}`).join("\n") : "" })}>Edit input</button>}</article>)}
        </section>
        {canEdit && <form className="st-card st-card-body" onSubmit={save}><h3>{form.sensorId ? "Edit fuel input" : "Add fuel input"}</h3><div className={styles.form}>
          <label>Input name<input required maxLength={120} value={form.name} onChange={event => set("name", event.target.value)} /></label>
          <label>Input type<select value={form.sourceType} onChange={event => set("sourceType", event.target.value)}>{["CAN","OBD","ANALOG","RS485","BLE","DIRECT"].map(type => <option key={type}>{type}</option>)}</select></label>
          <label>Telemetry attribute<input required list="fuel-observed-attributes" maxLength={80} pattern="[A-Za-z][A-Za-z0-9_]{0,79}" placeholder="Select an observed tank-level key" value={form.attributeKey} onChange={event => set("attributeKey", event.target.value)} /><datalist id="fuel-observed-attributes">{numeric.map(([key]) => <option value={key} key={key} />)}</datalist></label>
          <label>Reported unit<select value={form.unit} onChange={event => set("unit", event.target.value)}><option value="percent">Percent</option><option value="liters">Litres</option><option value="raw">Raw — calibration required</option></select></label>
          <label>Scale<input type="number" step="any" required min="0.000000001" value={form.scale} onChange={event => set("scale", event.target.value)} /></label>
          <label>Offset<input type="number" step="any" required value={form.offset} onChange={event => set("offset", event.target.value)} /></label>
          <label>Tank capacity (L)<input type="number" required min="0.1" max="30000" step="any" value={form.capacity} onChange={event => set("capacity", event.target.value)} /></label>
          {form.unit === "raw" && <div className={styles.wide}><span>Calibration points</span><CalibrationTable value={form.calibration} onChange={value => set("calibration", value)} disabled={busy} capacity={form.capacity ? Number(form.capacity) : undefined} /></div>}
        </div><p className="st-muted">Saving a different attribute, scale or unit starts a new measurement boundary. Supply a fresh curve for a raw input; a curve from another sensor is not valid.</p><div className="st-table-tools"><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save fuel input"}</button>{form.sensorId && <button type="button" className="st-button" disabled={busy} onClick={() => setForm(empty)}>Cancel edit</button>}</div></form>}
      </>}
    </div>
  </>;
}
