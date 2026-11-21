"use client";
import RowActions from "@/components/signature/RowActions";
import Modal from "@/components/signature/Modal";
import { realtimeTicket } from "@/lib/realtimeTicket";

import { useState, useEffect, useRef, useCallback } from "react";
import { FiSearch, FiPlus, FiX, FiCheckCircle, FiRefreshCw } from "react-icons/fi";
import { Device } from "@/admin/data/mockData";
import { OBJECT_ICON_OPTIONS, objectIconLabel, objectIconSvg, normaliseObjectIcon, type ObjectIconKey } from "@/lib/objectIcons";
import { useConfirm } from "@/components/signature/ConfirmDialog";

const STATUS_COLORS: Record<string, { bg: string; color: string }> = {
  Online:     { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
  Offline:    { bg: "var(--st-soft)", color: "var(--st-muted)" },
  Unassigned: { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
};

const ACTIVATION_COLORS: Record<string, { bg: string; color: string; label: string; pulse?: boolean }> = {
  UNACTIVATED:   { bg: "color-mix(in srgb, var(--st-amber) 12%, transparent)", color: "var(--st-muted)",  label: "Not Checked" },
  PENDING:       { bg: "color-mix(in srgb, var(--st-amber) 12%, transparent)",  color: "var(--st-amber)",  label: "Checking…",    pulse: true },
  ACTIVE:        { bg: "color-mix(in srgb, var(--st-green) 12%, transparent)",   color: "var(--st-green)",  label: "Live" },
  MISCONFIGURED: { bg: "color-mix(in srgb, var(--st-amber) 12%, transparent)",  color: "var(--st-amber)",  label: "Check Config" },
  UNREACHABLE:   { bg: "color-mix(in srgb, var(--st-red) 12%, transparent)",   color: "var(--st-red)",  label: "No Response" },
};

const DEVICE_TYPES = ["GPS Tracker", "Asset Tracker", "Dashcam", "Fuel Sensor"] as const;
const DEVICE_MODEL_SUGGESTIONS = ["TD-BLE", "MC202P", "ATC700", "FMB920", "FMC130", "GT06N", "GV300"] as const;
const FIRMWARE_OPTIONS = ["v4.2.1", "v4.1.0", "v3.8.2", "v2.1.0", "v1.9.0"];

type FormMode = "single" | "bulk";

function calibrationJson(value: string) {
  if (!value.trim()) return "";
  const points = value.split(/\r?\n/).filter(line => line.trim()).map((line) => {
    const [levelText, litersText] = line.split(",").map(part => part.trim());
    const level = Number(levelText);
    const liters = Number(litersText);
    if (!Number.isFinite(level) || !Number.isFinite(liters) || level < 1 || liters < 0) throw new Error("Each calibration row must be: raw level, litres");
    return { level, liters };
  }).sort((a, b) => a.level - b.level);
  if (points.length < 2) throw new Error("Add at least two calibration points, or leave calibration blank for linear conversion.");
  return JSON.stringify(points);
}

function calibrationText(value?: string | null) {
  if (!value) return "";
  try {
    const points = JSON.parse(value) as { level: number; liters: number }[];
    return points.map(point => `${point.level}, ${point.liters}`).join("\n");
  } catch { return ""; }
}

interface AddDeviceModalProps {
  onClose: () => void;
  onSuccess: (devices: Device[]) => void;
  orgs: { id: string; name: string }[];
  users: { id: string; displayName: string; email: string }[];
  devices: DeviceEx[];
}

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div>
      <label className="block text-xs font-semibold mb-1.5" style={{ color: "var(--st-muted)" }}>{label}</label>
      {children}
    </div>
  );
}

function Input({ ...props }: React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      {...props}
      className="w-full h-10 px-3 rounded-xl text-sm text-[var(--st-ink)] outline-none"
      style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }}
    />
  );
}

function Select({ children, ...props }: React.SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <select
      {...props}
      className="w-full h-10 px-3 rounded-xl text-sm text-[var(--st-ink)] outline-none"
      style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }}
    >
      {children}
    </select>
  );
}

function ObjectIconPreview({ icon, color = "var(--st-amber)" }: { icon?: string | null; color?: string }) {
  return (
    <span
      className="block h-[48px] w-[72px]"
      dangerouslySetInnerHTML={{ __html: objectIconSvg(icon, color) }}
    />
  );
}

function ObjectIconPicker({ value, onChange }: { value: string; onChange: (value: ObjectIconKey) => void }) {
  return (
    <div className="grid grid-cols-3 gap-2 sm:grid-cols-4">
      {OBJECT_ICON_OPTIONS.map((option) => {
        const active = normaliseObjectIcon(value) === option.key;
        return (
          <button
            key={option.key}
            type="button"
            onClick={() => onChange(option.key)}
            className="flex min-h-[92px] flex-col items-center justify-center gap-1.5 rounded-xl border text-[10px] font-bold transition"
            style={{
              borderColor: active ? "var(--st-blue)" : "var(--st-border)",
              background: active ? "var(--st-blue-soft)" : "var(--st-surface)",
              color: "var(--st-ink)",
            }}
            aria-pressed={active}
          >
            <ObjectIconPreview icon={option.key} />
            {option.label}
          </button>
        );
      })}
    </div>
  );
}

function AddDeviceModal({ onClose, onSuccess, orgs, users, devices }: AddDeviceModalProps) {
  const [mode, setMode] = useState<FormMode>("single");
  const [loading, setLoading] = useState(false);
  const [success, setSuccess] = useState(false);
  const [error, setError] = useState("");

  /* ── Single mode fields ── */
  const [imei, setImei]               = useState("");
  const [name, setName]               = useState("");
  const [type, setType]               = useState<string>("GPS Tracker");
  const [firmware, setFirmware]       = useState("v4.2.1");
  const [simNumber, setSimNumber]     = useState("");
  const [simApn, setSimApn]           = useState("");
  const [manufacturer, setManufacturer] = useState("GENERIC");
  const [model, setModel]             = useState("");
  const [simIccid, setSimIccid]       = useState("");
  const [mobileCarrier, setMobileCarrier] = useState("");
  const [objectIcon, setObjectIcon]       = useState("car");
  const [smsCommandPassword, setSmsCommandPassword] = useState("");
  const [serialNo, setSerialNo]       = useState("");
  const [assignMode, setAssignMode]   = useState<"org" | "user">("org");
  const [assignOrg, setAssignOrg]     = useState("");
  const [assignUser, setAssignUser]   = useState("");
  const [assignVehicle, setAssignVehicle] = useState("");
  const [notes, setNotes]             = useState("");
  const [bleMacAddress, setBleMacAddress] = useState("");
  const [gatewayDeviceId, setGatewayDeviceId] = useState("");
  const [fuelMeasurementRange, setFuelMeasurementRange] = useState("4095");
  const [tankCapacityLiters, setTankCapacityLiters] = useState("");
  const [fuelCalibration, setFuelCalibration] = useState("");
  const [sensorBatteryLowMv, setSensorBatteryLowMv] = useState("3200");

  /* ── Bulk mode fields ── */
  const [bulkImeis, setBulkImeis]     = useState("");
  const [bulkType, setBulkType]       = useState<string>("GPS Tracker");
  const [bulkFirmware, setBulkFirmware] = useState("v4.2.1");
  const [bulkAssignMode, setBulkAssignMode] = useState<"org" | "user">("org");
  const [bulkOrg, setBulkOrg]         = useState("");
  const [bulkUser, setBulkUser]       = useState("");
  const [bulkSimNumber, setBulkSimNumber] = useState("");
  const [bulkManufacturer, setBulkManufacturer] = useState("");
  const [bulkObjectIcon, setBulkObjectIcon] = useState("car");

  function validateImei(v: string) {
    return /^\d{15}$/.test(v.trim());
  }

  async function handleSingleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    const isFuelSensor = type === "Fuel Sensor";
    const isDashcam = type === "Dashcam";
    if (!isFuelSensor && !validateImei(imei)) { setError("IMEI must be exactly 15 digits."); return; }
    if (isFuelSensor && !/^[A-Za-z0-9_-]{6,32}$/.test(imei.trim())) { setError("Enter the 6-32 character serial number printed on the TD-BLE sensor."); return; }
    if (isFuelSensor && !/^(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$/.test(bleMacAddress.trim())) { setError("Enter a valid BLE MAC address, for example AA:BB:CC:DD:EE:FF."); return; }
    if (isFuelSensor && (!gatewayDeviceId || Number(tankCapacityLiters) <= 0)) { setError("Select a gateway tracker and enter the tank capacity."); return; }
    if (isDashcam && !/^\d{6,20}$/.test(serialNo.trim())) { setError("Dashcam Device ID must contain 6 to 20 digits."); return; }
    let fuelCalibrationJson = "";
    try { fuelCalibrationJson = isFuelSensor ? calibrationJson(fuelCalibration) : ""; }
    catch (cause) { setError(cause instanceof Error ? cause.message : "Invalid calibration table."); return; }

    setLoading(true);
    try {
      const payload: Record<string, unknown> = {
        imeis: [imei.trim()], name, type, firmware, serialNo,
        vehicle: assignVehicle, notes, objectIcon,
        simNumber, simApn, manufacturer, model, simIccid, mobileCarrier, smsCommandPassword,
        ...(isDashcam ? { gatewayDeviceId: gatewayDeviceId || null } : {}),
        ...(isFuelSensor ? {
          bleMacAddress, gatewayDeviceId, fuelMeasurementRange: Number(fuelMeasurementRange),
          tankCapacityLiters: Number(tankCapacityLiters), fuelCalibrationJson,
          sensorBatteryLowMv: Number(sensorBatteryLowMv),
        } : {}),
      };
      if (assignMode === "org" && assignOrg) payload.orgId = assignOrg;
      if (assignMode === "user" && assignUser) payload.userId = assignUser;

      const resp = await fetch("/api/admin/devices", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(payload),
      });
      if (!resp.ok) {
        const d = await resp.json().catch(() => null) as { message?: string } | null;
        setError(d?.message ?? "Failed to add device.");
        return;
      }
      const org = orgs.find(o => o.id === assignOrg);
      const user = users.find(u => u.id === assignUser);
      const newDevice: Device = {
        id: `d${Date.now()}`,
        imei: imei.trim(),
        type: type as Device["type"],
        firmware,
        vehicle: assignVehicle || "—",
        orgId: assignOrg || null,
        orgName: org?.name ?? "Unassigned",
        status: "Unassigned",
        lastPing: "Never",
        objectIcon,
      };
      void user;
      setSuccess(true);
      onSuccess([newDevice]);
    } finally {
      setLoading(false);
    }
  }

  async function handleBulkSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError("");
    const lines = bulkImeis.split("\n").map(l => l.trim()).filter(Boolean);
    if (lines.length === 0) { setError("Enter at least one IMEI."); return; }
    const invalid = lines.filter(l => !validateImei(l));
    if (invalid.length > 0) { setError(`Invalid IMEI(s): ${invalid.slice(0, 3).join(", ")}${invalid.length > 3 ? "…" : ""}`); return; }

    setLoading(true);
    try {
      const bulkPayload: Record<string, unknown> = {
        imeis: lines, type: bulkType, firmware: bulkFirmware,
        simNumber: bulkSimNumber, manufacturer: bulkManufacturer, objectIcon: bulkObjectIcon,
      };
      if (bulkAssignMode === "org" && bulkOrg) bulkPayload.orgId = bulkOrg;
      if (bulkAssignMode === "user" && bulkUser) bulkPayload.userId = bulkUser;

      const resp = await fetch("/api/admin/devices", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(bulkPayload),
      });
      if (!resp.ok) {
        const d = await resp.json().catch(() => null) as { message?: string } | null;
        setError(d?.message ?? "Failed to add devices.");
        return;
      }
      const org = orgs.find(o => o.id === bulkOrg);
      const newDevices: Device[] = lines.map((im, i) => ({
        id: `d${Date.now()}${i}`,
        imei: im,
        type: bulkType as Device["type"],
        firmware: bulkFirmware,
        vehicle: "—",
        orgId: bulkOrg || null,
        orgName: org?.name ?? "Unassigned",
        status: "Unassigned" as const,
        lastPing: "Never",
        objectIcon: bulkObjectIcon,
      }));
      setSuccess(true);
      onSuccess(newDevices);
    } finally {
      setLoading(false);
    }
  }

  return (
    <Modal title="Add devices" onClose={onClose} busy={loading} className="st-legacy-device-modal">
      <div className="w-full max-w-lg rounded-3xl" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)", maxHeight: "90vh", overflowY: "auto" }}>

        {/* Header */}
        <div className="flex items-center justify-between px-6 pt-6 pb-4" style={{ borderBottom: "1px solid var(--st-line)" }}>
          <div>
            <h2 className="text-base font-bold text-[var(--st-ink)]">Add Device(s)</h2>
            <p className="text-xs mt-0.5" style={{ color: "var(--st-muted)" }}>Register new hardware to the platform inventory</p>
          </div>
          <button onClick={onClose} className="w-8 h-8 rounded-lg flex items-center justify-center hover:bg-[var(--st-soft)]" style={{ color: "var(--st-muted)" }}>
            <FiX size={15} />
          </button>
        </div>

        {success ? (
          <div className="p-8 flex flex-col items-center gap-4 text-center">
            <FiCheckCircle size={40} style={{ color: "var(--st-green)" }} />
            <div className="text-[var(--st-ink)] font-bold text-base">Device(s) added successfully!</div>
            <p className="text-xs" style={{ color: "var(--st-muted)" }}>They appear as <strong style={{ color: "var(--st-amber)" }}>Unassigned</strong> in the table until linked to a vehicle.</p>
            <button onClick={onClose} className="h-9 px-6 rounded-xl text-sm font-bold text-[var(--st-ink)]" style={{ background: "var(--st-amber)" }}>Done</button>
          </div>
        ) : (
          <>
            {/* Mode tabs */}
            <div className="flex gap-1 mx-6 mt-5 rounded-xl p-1" style={{ background: "var(--st-soft)", width: "fit-content" }}>
              {(["single", "bulk"] as FormMode[]).map(m => (
                <button key={m} onClick={() => { setMode(m); setError(""); }}
                  className="h-8 px-5 rounded-lg text-xs font-semibold capitalize transition-colors"
                  style={{ background: mode === m ? "var(--st-button)" : "transparent", color: mode === m ? "var(--st-surface)" : "var(--st-muted)" }}>
                  {m === "single" ? "Single Device" : "Bulk Import"}
                </button>
              ))}
            </div>

            {error && (
              <div className="mx-6 mt-4 rounded-xl px-4 py-3 text-xs font-semibold" style={{ background: "color-mix(in srgb, var(--st-red) 10%, transparent)", color: "var(--st-red)", border: "1px solid color-mix(in srgb, var(--st-red) 20%, transparent)" }}>
                {error}
              </div>
            )}

            {/* ── SINGLE FORM ── */}
            {mode === "single" && (
              <form onSubmit={handleSingleSubmit} className="p-6 space-y-4">
                <div className="grid grid-cols-2 gap-3">
                  <div className="col-span-2">
                    <Field label="Device Name *">
                      <Input required placeholder="e.g. Delivery Van 12" value={name} onChange={e => setName(e.target.value)} maxLength={120} />
                    </Field>
                  </div>
                  <div className="col-span-2">
                    <Field label={type === "Fuel Sensor" ? "Sensor Serial Number *" : "IMEI Number *"}>
                      <Input required placeholder={type === "Fuel Sensor" ? "Serial number on sensor head" : "352749081299010"} value={imei} onChange={e => setImei(e.target.value)} maxLength={type === "Fuel Sensor" ? 32 : 15} />
                    </Field>
                  </div>
                  <Field label="Device Type *">
                    <Select value={type} onChange={e => {
                      const nextType = e.target.value;
                      setType(nextType);
                      if (nextType === "Dashcam") {
                        setManufacturer("METTAX");
                        setModel("MC202P");
                      } else if (nextType === "Fuel Sensor") {
                        setManufacturer("ESCORT");
                        setModel("TD-BLE");
                      }
                    }}>
                      {DEVICE_TYPES.map(t => <option key={t} value={t}>{t}</option>)}
                    </Select>
                  </Field>
                  {type === "Dashcam" && <>
                    <Field label="Device ID *"><Input required inputMode="numeric" placeholder="e.g. 628072025645" value={serialNo} onChange={e => setSerialNo(e.target.value.replace(/\D/g, ""))} maxLength={20} /></Field>
                    <Field label="Assigned Vehicle (optional)"><Select value={gatewayDeviceId} onChange={e => setGatewayDeviceId(e.target.value)}><option value="">Standalone dashcam</option>{devices.filter(d => d.type !== "Fuel Sensor" && d.type !== "Dashcam").map(d => <option key={d.id} value={d.id}>{d.name || d.imei} ({d.imei})</option>)}</Select></Field>
                  </>}
                  {type === "Fuel Sensor" && <>
                    <Field label="BLE MAC Address *"><Input required placeholder="AA:BB:CC:DD:EE:FF" value={bleMacAddress} onChange={e => setBleMacAddress(e.target.value.toUpperCase())} /></Field>
                    <Field label="Assigned Vehicle / Gateway Tracker *"><Select required value={gatewayDeviceId} onChange={e => setGatewayDeviceId(e.target.value)}><option value="">Select vehicle tracker</option>{devices.filter(d => d.type !== "Fuel Sensor" && d.type !== "Dashcam").map(d => <option key={d.id} value={d.id}>{d.name || d.imei} ({d.imei})</option>)}</Select></Field>
                    <Field label="Measurement Range"><Select value={fuelMeasurementRange} onChange={e => setFuelMeasurementRange(e.target.value)}><option value="4095">1-4095 (recommended)</option><option value="1023">1-1023 (sensor under 500 mm)</option></Select></Field>
                    <Field label="Tank Capacity (litres) *"><Input required type="number" min="1" step="0.1" placeholder="e.g. 300" value={tankCapacityLiters} onChange={e => setTankCapacityLiters(e.target.value)} /></Field>
                    <Field label="Low Sensor Battery (mV)"><Input type="number" min="2500" max="4000" value={sensorBatteryLowMv} onChange={e => setSensorBatteryLowMv(e.target.value)} /></Field>
                    <div className="col-span-2"><Field label="Tank Calibration Points (raw level, litres)"><textarea rows={4} placeholder={"1, 0\n850, 75\n1900, 150\n4095, 300"} value={fuelCalibration} onChange={e => setFuelCalibration(e.target.value)} className="w-full rounded-xl px-3 py-2 font-mono text-xs text-[var(--st-ink)] outline-none" style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)", resize: "vertical" }} /><p className="mt-1 text-[10px] text-[var(--st-muted)]">Enter the Escort Configurator table in ascending order. When blank, Smart Tracker uses linear conversion.</p></Field></div>
                  </>}
                  <Field label="Firmware Version">
                    <Select value={firmware} onChange={e => setFirmware(e.target.value)}>
                      {FIRMWARE_OPTIONS.map(f => <option key={f} value={f}>{f}</option>)}
                    </Select>
                  </Field>
                  <div className="col-span-2">
                    <Field label={`Object Icon: ${objectIconLabel(objectIcon)}`}>
                      <ObjectIconPicker value={objectIcon} onChange={setObjectIcon} />
                    </Field>
                  </div>
                  <Field label="SIM ICCID">
                    <Input placeholder="e.g. 8901…" value={simIccid} onChange={e => setSimIccid(e.target.value)} />
                  </Field>
                  {type !== "Dashcam" && <Field label="Serial Number">
                    <Input placeholder="e.g. SN-00123456" value={serialNo} onChange={e => setSerialNo(e.target.value)} />
                  </Field>}
                </div>

                <div className="grid grid-cols-2 gap-3">
                  {type !== "Fuel Sensor" && <Field label="SIM Phone Number *">
                    <Input required placeholder="e.g. 2348012345678" value={simNumber} onChange={e => setSimNumber(e.target.value)} />
                  </Field>}
                  <Field label="Manufacturer *">
                    <Select required value={manufacturer} onChange={e => setManufacturer(e.target.value)}>
                      <option value="GENERIC">Generic</option>
                      <option value="ESCORT">Escort</option>
                      <option value="TELTONIKA">Teltonika</option>
                      <option value="CONCOX">Concox / Queclink</option>
                      <option value="COBAN">Coban</option>
                      <option value="MEITRACK">Meitrack</option>
                      <option value="METTAX">MettaX</option>
                    </Select>
                  </Field>
                  <Field label="Device Model *">
                    <Input required list="device-model-suggestions" placeholder="e.g. ATC700, GT06N or FMB920" value={model} onChange={e => setModel(e.target.value)} />
                    <datalist id="device-model-suggestions">
                      {DEVICE_MODEL_SUGGESTIONS.map(option => <option key={option} value={option} />)}
                    </datalist>
                  </Field>
                  {type !== "Fuel Sensor" && <Field label="SIM APN *">
                    <Input required placeholder="e.g. internet" value={simApn} onChange={e => setSimApn(e.target.value)} />
                  </Field>}
                  {type !== "Fuel Sensor" && <Field label="Mobile Carrier">
                    <Input placeholder="e.g. MTN" value={mobileCarrier} onChange={e => setMobileCarrier(e.target.value)} />
                  </Field>}
                  {type !== "Fuel Sensor" && <Field label="Tracker SMS Password">
                    <Input type="password" placeholder="Optional; encrypted" value={smsCommandPassword} onChange={e => setSmsCommandPassword(e.target.value)} />
                  </Field>}
                </div>

                <div style={{ borderTop: "1px solid var(--st-line)", paddingTop: "1rem" }}>
                  <div className="flex items-center justify-between mb-3">
                    <div className="text-xs font-bold" style={{ color: "var(--st-muted)" }}>ASSIGNMENT *</div>
                    <div className="flex rounded-lg overflow-hidden text-[10px] font-bold" style={{ border: "1px solid var(--st-line)" }}>
                      {(["org", "user"] as const).map(m => (
                        <button key={m} type="button"
                          onClick={() => setAssignMode(m)}
                          className="h-7 px-3 transition-colors"
                          style={{ background: assignMode === m ? "var(--st-button)" : "transparent", color: assignMode === m ? "var(--st-surface)" : "var(--st-muted)" }}>
                          {m === "org" ? "Organisation" : "User"}
                        </button>
                      ))}
                    </div>
                  </div>
                  <div className="grid grid-cols-2 gap-3">
                    {assignMode === "org" ? (
                      <Field label="Assign to Organisation">
                        <Select required value={assignOrg} onChange={e => setAssignOrg(e.target.value)}>
                          <option value="">— None —</option>
                          {orgs.map(o => <option key={o.id} value={o.id}>{o.name}</option>)}
                        </Select>
                      </Field>
                    ) : (
                      <Field label="Assign to User">
                        <Select required value={assignUser} onChange={e => setAssignUser(e.target.value)}>
                          <option value="">— None —</option>
                          {users.map(u => <option key={u.id} value={u.id}>{u.displayName} ({u.email})</option>)}
                        </Select>
                      </Field>
                    )}
                    <Field label="Vehicle Plate / Name">
                      <Input required placeholder="e.g. LAS-001-AA" value={assignVehicle} onChange={e => setAssignVehicle(e.target.value)} />
                    </Field>
                  </div>
                </div>

                <Field label="Notes">
                  <textarea
                    rows={2}
                    placeholder="Any additional notes about this device…"
                    value={notes}
                    onChange={e => setNotes(e.target.value)}
                    className="w-full px-3 py-2 rounded-xl text-sm text-[var(--st-ink)] outline-none"
                    style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)", resize: "none" }}
                  />
                </Field>

                <div className="flex gap-3 pt-2">
                  <button type="button" onClick={onClose} className="flex-1 h-10 rounded-xl text-sm font-semibold" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>
                    Cancel
                  </button>
                  <button type="submit" disabled={loading}
                    className="flex-1 h-10 rounded-xl text-sm font-bold text-[var(--st-ink)] disabled:opacity-50"
                    style={{ background: "var(--st-amber)" }}>
                    {loading ? "Adding…" : "Add Device"}
                  </button>
                </div>
              </form>
            )}

            {/* ── BULK FORM ── */}
            {mode === "bulk" && (
              <form onSubmit={handleBulkSubmit} className="p-6 space-y-4">
                <Field label="IMEI Numbers — one per line *">
                  <textarea
                    rows={7}
                    required
                    value={bulkImeis}
                    onChange={e => setBulkImeis(e.target.value)}
                    placeholder={"352749081299010\n352749081299011\n352749081299012"}
                    className="w-full px-3 py-2 rounded-xl text-sm text-[var(--st-ink)] outline-none font-mono"
                    style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)", resize: "vertical" }}
                  />
                  <div className="mt-1 text-[10px]" style={{ color: "var(--st-muted)" }}>
                    {bulkImeis.split("\n").filter(l => l.trim()).length} IMEI(s) entered
                  </div>
                </Field>

                <div className="grid grid-cols-2 gap-3">
                  <Field label="Device Type">
                    <Select value={bulkType} onChange={e => setBulkType(e.target.value)}>
                      {DEVICE_TYPES.map(t => <option key={t} value={t}>{t}</option>)}
                    </Select>
                  </Field>
                  <Field label="Firmware Version">
                    <Select value={bulkFirmware} onChange={e => setBulkFirmware(e.target.value)}>
                      {FIRMWARE_OPTIONS.map(f => <option key={f} value={f}>{f}</option>)}
                    </Select>
                  </Field>
                  <Field label="SIM Phone Number (all)">
                    <Input placeholder="e.g. 2348012345678" value={bulkSimNumber} onChange={e => setBulkSimNumber(e.target.value)} />
                  </Field>
                  <Field label="Manufacturer">
                    <Select value={bulkManufacturer} onChange={e => setBulkManufacturer(e.target.value)}>
                      <option value="">— Generic —</option>
                      <option value="TELTONIKA">Teltonika</option>
                      <option value="CONCOX">Concox / Queclink</option>
                      <option value="COBAN">Coban</option>
                      <option value="MEITRACK">Meitrack</option>
                    </Select>
                  </Field>
                  <div className="col-span-2">
                    <Field label={`Object Icon: ${objectIconLabel(bulkObjectIcon)}`}>
                      <ObjectIconPicker value={bulkObjectIcon} onChange={setBulkObjectIcon} />
                    </Field>
                  </div>
                </div>

                <div>
                  <div className="flex items-center justify-between mb-2">
                    <div className="text-xs font-bold" style={{ color: "var(--st-muted)" }}>ASSIGN ALL TO (optional)</div>
                    <div className="flex rounded-lg overflow-hidden text-[10px] font-bold" style={{ border: "1px solid var(--st-line)" }}>
                      {(["org", "user"] as const).map(m => (
                        <button key={m} type="button"
                          onClick={() => setBulkAssignMode(m)}
                          className="h-7 px-3 transition-colors"
                          style={{ background: bulkAssignMode === m ? "var(--st-button)" : "transparent", color: bulkAssignMode === m ? "var(--st-surface)" : "var(--st-muted)" }}>
                          {m === "org" ? "Organisation" : "User"}
                        </button>
                      ))}
                    </div>
                  </div>
                  {bulkAssignMode === "org" ? (
                    <Select value={bulkOrg} onChange={e => setBulkOrg(e.target.value)}>
                      <option value="">— None —</option>
                      {orgs.map(o => <option key={o.id} value={o.id}>{o.name}</option>)}
                    </Select>
                  ) : (
                    <Select value={bulkUser} onChange={e => setBulkUser(e.target.value)}>
                      <option value="">— None —</option>
                      {users.map(u => <option key={u.id} value={u.id}>{u.displayName} ({u.email})</option>)}
                    </Select>
                  )}
                </div>

                <div className="rounded-xl px-4 py-3 text-xs" style={{ background: "color-mix(in srgb, var(--st-amber) 8%, transparent)", border: "1px solid color-mix(in srgb, var(--st-amber) 20%, transparent)", color: "var(--st-amber)" }}>
                  All devices will be added as <strong>Unassigned</strong> unless an org or user is selected. Vehicle assignment must be done individually after import.
                </div>

                <div className="flex gap-3 pt-2">
                  <button type="button" onClick={onClose} className="flex-1 h-10 rounded-xl text-sm font-semibold" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>
                    Cancel
                  </button>
                  <button type="submit" disabled={loading}
                    className="flex-1 h-10 rounded-xl text-sm font-bold text-[var(--st-ink)] disabled:opacity-50"
                    style={{ background: "var(--st-amber)" }}>
                    {loading ? "Importing…" : `Import ${bulkImeis.split("\n").filter(l => l.trim()).length || 0} Device(s)`}
                  </button>
                </div>
              </form>
            )}
          </>
        )}
      </div>
    </Modal>
  );
}

interface EditDeviceModalProps {
  device: DeviceEx;
  devices: DeviceEx[];
  onClose: () => void;
  onSuccess: () => void;
}

function EditDeviceModal({ device, devices, onClose, onSuccess }: EditDeviceModalProps) {
  const [name, setName] = useState(device.name ?? "");
  const [deviceType, setDeviceType] = useState<string>(device.type ?? "GPS Tracker");
  const [firmware, setFirmware] = useState(device.firmware ?? "");
  const [serialNo, setSerialNo] = useState(device.serialNo ?? "");
  const [vehiclePlate, setVehiclePlate] = useState(device.vehicle === "—" ? "" : device.vehicle);
  const [simNumber, setSimNumber] = useState(device.simNumber ?? "");
  const [simApn, setSimApn] = useState(device.simApn ?? "");
  const [manufacturer, setManufacturer] = useState(device.manufacturer ?? "");
  const [model, setModel] = useState(device.model ?? "");
  const [simIccid, setSimIccid] = useState(device.simIccid ?? "");
  const [mobileCarrier, setMobileCarrier] = useState(device.mobileCarrier ?? "");
  const [objectIcon, setObjectIcon] = useState(normaliseObjectIcon(device.objectIcon));
  const [smsCommandPassword, setSmsCommandPassword] = useState("");
  const [notes, setNotes] = useState(device.notes ?? "");
  const [bleMacAddress, setBleMacAddress] = useState(device.bleMacAddress ?? "");
  const [gatewayDeviceId, setGatewayDeviceId] = useState(device.gatewayDeviceId ?? "");
  const [fuelMeasurementRange, setFuelMeasurementRange] = useState(String(device.fuelMeasurementRange ?? 4095));
  const [tankCapacityLiters, setTankCapacityLiters] = useState(String(device.tankCapacityLiters ?? ""));
  const [fuelCalibration, setFuelCalibration] = useState(calibrationText(device.fuelCalibrationJson));
  const [sensorBatteryLowMv, setSensorBatteryLowMv] = useState(String(device.sensorBatteryLowMv ?? 3200));
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!name.trim()) {
      setError("Device name is required.");
      return;
    }
    setError("");
    const isFuelSensor = deviceType === "Fuel Sensor";
    const isDashcam = deviceType === "Dashcam";
    if (isDashcam && !/^\d{6,20}$/.test(serialNo.trim())) {
      setError("Dashcam Device ID must contain 6 to 20 digits.");
      return;
    }
    let fuelCalibrationJson = "";
    try { fuelCalibrationJson = isFuelSensor ? calibrationJson(fuelCalibration) : ""; }
    catch (cause) { setError(cause instanceof Error ? cause.message : "Invalid calibration table."); return; }
    setLoading(true);
    try {
      const response = await fetch(`/api/admin/devices/${device.id}`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ name, deviceType, firmware, serialNo, vehiclePlate, simNumber, simApn, manufacturer, model, simIccid, mobileCarrier, objectIcon, ...(smsCommandPassword ? { smsCommandPassword } : {}), notes, ...(isDashcam ? { gatewayDeviceId: gatewayDeviceId || null } : {}), ...(isFuelSensor ? { bleMacAddress, gatewayDeviceId, fuelMeasurementRange: Number(fuelMeasurementRange), tankCapacityLiters: Number(tankCapacityLiters), fuelCalibrationJson, sensorBatteryLowMv: Number(sensorBatteryLowMv) } : {}) }),
      });
      if (!response.ok) {
        const data = await response.json().catch(() => null) as { message?: string } | null;
        setError(data?.message ?? "Failed to update device.");
        return;
      }
      onSuccess();
    } finally {
      setLoading(false);
    }
  }

  return (
    <Modal title="Edit device" onClose={onClose} busy={loading} className="st-legacy-device-modal">
      <form onSubmit={submit} className="w-full max-w-lg rounded-3xl" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)", maxHeight: "90vh", overflowY: "auto" }}>
        <div className="flex items-center justify-between px-6 pt-6 pb-4" style={{ borderBottom: "1px solid var(--st-line)" }}>
          <div>
            <h2 className="text-base font-bold text-[var(--st-ink)]">Edit Device</h2>
            <p className="text-xs mt-0.5 font-mono" style={{ color: "var(--st-muted)" }}>{device.imei}</p>
          </div>
          <button type="button" onClick={onClose} className="w-8 h-8 rounded-lg flex items-center justify-center hover:bg-[var(--st-soft)]" style={{ color: "var(--st-muted)" }}><FiX size={15} /></button>
        </div>
        <div className="p-6 space-y-4">
          {error && <div className="rounded-xl px-4 py-3 text-xs font-semibold" style={{ background: "color-mix(in srgb, var(--st-red) 10%, transparent)", color: "var(--st-red)", border: "1px solid color-mix(in srgb, var(--st-red) 20%, transparent)" }}>{error}</div>}
          <div className="grid grid-cols-2 gap-3">
            <div className="col-span-2"><Field label="Device Name *"><Input required value={name} onChange={e => setName(e.target.value)} /></Field></div>
            <Field label="Device Type"><Select value={deviceType} onChange={e => {
              const nextType = e.target.value;
              setDeviceType(nextType);
              if (nextType === "Dashcam") {
                setManufacturer("METTAX");
                setModel("MC202P");
              } else if (nextType === "Fuel Sensor") {
                setManufacturer("ESCORT");
                setModel("TD-BLE");
              }
            }}>{DEVICE_TYPES.map(type => <option key={type} value={type}>{type}</option>)}</Select></Field>
            <Field label="Firmware Version"><Input value={firmware} onChange={e => setFirmware(e.target.value)} /></Field>
            <div className="col-span-2"><Field label={`Object Icon: ${objectIconLabel(objectIcon)}`}><ObjectIconPicker value={objectIcon} onChange={setObjectIcon} /></Field></div>
            {deviceType === "Dashcam" && <>
              <Field label="Device ID *"><Input required inputMode="numeric" value={serialNo} onChange={e => setSerialNo(e.target.value.replace(/\D/g, ""))} maxLength={20} /></Field>
              <Field label="Assigned Vehicle (optional)"><Select value={gatewayDeviceId} onChange={e => setGatewayDeviceId(e.target.value)}><option value="">Standalone dashcam</option>{devices.filter(item => item.id !== device.id && item.type !== "Fuel Sensor" && item.type !== "Dashcam").map(item => <option key={item.id} value={item.id}>{item.name || item.imei} ({item.imei})</option>)}</Select></Field>
            </>}
            {deviceType === "Fuel Sensor" && <>
              <Field label="BLE MAC Address *"><Input required value={bleMacAddress} onChange={e => setBleMacAddress(e.target.value.toUpperCase())} /></Field>
              <Field label="Assigned Vehicle / Gateway Tracker *"><Select required value={gatewayDeviceId} onChange={e => setGatewayDeviceId(e.target.value)}><option value="">Select vehicle tracker</option>{devices.filter(item => item.id !== device.id && item.type !== "Fuel Sensor" && item.type !== "Dashcam").map(item => <option key={item.id} value={item.id}>{item.name || item.imei} ({item.imei})</option>)}</Select></Field>
              <Field label="Measurement Range"><Select value={fuelMeasurementRange} onChange={e => setFuelMeasurementRange(e.target.value)}><option value="4095">1-4095 (recommended)</option><option value="1023">1-1023 (under 500 mm)</option></Select></Field>
              <Field label="Tank Capacity (litres) *"><Input required type="number" min="1" step="0.1" value={tankCapacityLiters} onChange={e => setTankCapacityLiters(e.target.value)} /></Field>
              <Field label="Low Sensor Battery (mV)"><Input type="number" min="2500" max="4000" value={sensorBatteryLowMv} onChange={e => setSensorBatteryLowMv(e.target.value)} /></Field>
              <div className="col-span-2"><Field label="Tank Calibration Points (raw level, litres)"><textarea rows={4} value={fuelCalibration} onChange={e => setFuelCalibration(e.target.value)} className="w-full rounded-xl px-3 py-2 font-mono text-xs text-[var(--st-ink)] outline-none" style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }} /></Field></div>
            </>}
            <Field label="SIM ICCID"><Input value={simIccid} onChange={e => setSimIccid(e.target.value)} /></Field>
            {deviceType !== "Dashcam" && <Field label="Serial Number"><Input value={serialNo} onChange={e => setSerialNo(e.target.value)} /></Field>}
            <Field label="SIM Phone Number"><Input value={simNumber} onChange={e => setSimNumber(e.target.value)} /></Field>
            <Field label="SIM APN"><Input value={simApn} onChange={e => setSimApn(e.target.value)} /></Field>
            <Field label="Manufacturer"><Select value={manufacturer} onChange={e => setManufacturer(e.target.value)}><option value="">— Generic —</option><option value="TELTONIKA">Teltonika</option><option value="CONCOX">Concox / Queclink</option><option value="COBAN">Coban</option><option value="MEITRACK">Meitrack</option><option value="METTAX">MettaX</option></Select></Field>
            <Field label="Device Model"><Input list="edit-device-model-suggestions" value={model} onChange={e => setModel(e.target.value)} /><datalist id="edit-device-model-suggestions">{DEVICE_MODEL_SUGGESTIONS.map(option => <option key={option} value={option} />)}</datalist></Field>
            <Field label="Mobile Carrier"><Input value={mobileCarrier} onChange={e => setMobileCarrier(e.target.value)} /></Field>
            <Field label={device.hasSmsCommandPassword ? "Replace Tracker SMS Password" : "Tracker SMS Password"}><Input type="password" placeholder={device.hasSmsCommandPassword ? "Leave blank to keep current password" : "Optional; encrypted"} value={smsCommandPassword} onChange={e => setSmsCommandPassword(e.target.value)} /></Field>
            <Field label="Vehicle Plate / Name"><Input value={vehiclePlate} onChange={e => setVehiclePlate(e.target.value)} /></Field>
          </div>
          <Field label="Notes"><textarea rows={3} value={notes} onChange={e => setNotes(e.target.value)} className="w-full px-3 py-2 rounded-xl text-sm text-[var(--st-ink)] outline-none" style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)", resize: "none" }} /></Field>
          <div className="flex gap-3 pt-2">
            <button type="button" onClick={onClose} className="flex-1 h-10 rounded-xl text-sm font-semibold" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>Cancel</button>
            <button type="submit" disabled={loading} className="flex-1 h-10 rounded-xl text-sm font-bold text-[var(--st-ink)] disabled:opacity-50" style={{ background: "var(--st-amber)" }}>{loading ? "Saving…" : "Save Changes"}</button>
          </div>
        </div>
      </form>
    </Modal>
  );
}

type DeviceEx = Device & {
  name?: string | null;
  ownerId?: string | null;
  ownerName?: string | null;
  assignedUserIds: string[];
  assignedUserNames: string[];
  simCard?: string | null;
  serialNo?: string | null;
  notes?: string | null;
  simNumber?: string | null;
  simApn?: string | null;
  manufacturer?: string | null;
  model?: string | null;
  simIccid?: string | null;
  mobileCarrier?: string | null;
  objectIcon?: string | null;
  bleMacAddress?: string | null;
  gatewayDeviceId?: string | null;
  gatewayDeviceName?: string | null;
  fuelMeasurementRange?: number | null;
  tankCapacityLiters?: number | null;
  fuelCalibrationJson?: string | null;
  sensorBatteryLowMv?: number | null;
  hasSmsCommandPassword?: boolean;
  activationStatus: string;
  activationAttempts: number;
  activationAttemptedAt?: string | null;
  activationConfirmedAt?: string | null;
  lastSmsReply?: string | null;
  serverConfigured: boolean;
  apnConfigured: boolean;
};

// Map backend AdminDeviceDto → local DeviceEx shape
// eslint-disable-next-line @typescript-eslint/no-explicit-any
function fromApiDto(d: any): DeviceEx {
  return {
    id: d.id,
    imei: d.imei ?? d.name ?? "—",
    name: d.name ?? d.imei ?? "",
    type: (d.deviceType as Device["type"]) ?? "GPS Tracker",
    firmware: d.firmware ?? "",
    simCard: d.simCard ?? "",
    serialNo: d.serialNo ?? "",
    notes: d.notes ?? "",
    simNumber: d.simNumber ?? "",
    simApn: d.simApn ?? "",
    manufacturer: d.manufacturer ?? "",
    model: d.model ?? "",
    simIccid: d.simIccid ?? "",
    mobileCarrier: d.mobileCarrier ?? "",
    objectIcon: d.objectIcon ?? "car",
    bleMacAddress: d.bleMacAddress ?? "",
    gatewayDeviceId: d.gatewayDeviceId ?? null,
    gatewayDeviceName: d.gatewayDeviceName ?? null,
    fuelMeasurementRange: d.fuelMeasurementRange ?? null,
    tankCapacityLiters: d.tankCapacityLiters ?? null,
    fuelCalibrationJson: d.fuelCalibrationJson ?? null,
    sensorBatteryLowMv: d.sensorBatteryLowMv ?? null,
    hasSmsCommandPassword: d.hasSmsCommandPassword ?? false,
    vehicle: d.vehiclePlate ?? "",
    orgId: d.organisationId ?? null,
    orgName: d.organisationName ?? (d.organisationId ? d.organisationId : "—"),
    ownerId: d.ownerId ?? null,
    ownerName: d.ownerName ?? null,
    assignedUserIds: Array.isArray(d.assignedUserIds) ? d.assignedUserIds : (d.ownerId ? [d.ownerId] : []),
    assignedUserNames: Array.isArray(d.assignedUserNames) ? d.assignedUserNames : (d.ownerName ? [d.ownerName] : []),
    activationStatus: d.activationStatus ?? "UNACTIVATED",
    activationAttempts: d.activationAttempts ?? 0,
    activationAttemptedAt: d.activationAttemptedAt ?? null,
    activationConfirmedAt: d.activationConfirmedAt ?? null,
    lastSmsReply: d.lastSmsReply ?? null,
    serverConfigured: d.serverConfigured ?? false,
    apnConfigured: d.apnConfigured ?? false,
    status: (d.status === "Assigned" ? "Online" : d.status) as Device["status"],
    lastPing: d.createdAt ? new Date(d.createdAt).toLocaleDateString() : "Never",
  };
}

function UserAssignmentModal({ device, users, saving, onClose, onSave }: {
  device: DeviceEx;
  users: { id: string; displayName: string; email: string }[];
  saving: boolean;
  onClose: () => void;
  onSave: (userIds: string[]) => void;
}) {
  const [selected, setSelected] = useState<string[]>(device.assignedUserIds);
  const [query, setQuery] = useState("");
  const visibleUsers = users.filter(user => `${user.displayName} ${user.email}`.toLowerCase().includes(query.toLowerCase()));

  function toggle(userId: string) {
    setSelected(current => current.includes(userId) ? current.filter(id => id !== userId) : [...current, userId]);
  }

  return (
    <Modal title="Assign users" onClose={onClose} busy={saving} className="st-legacy-device-modal">
      <div className="w-full max-w-md rounded-2xl" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)" }}>
        <div className="flex items-center justify-between px-5 py-4" style={{ borderBottom: "1px solid var(--st-line)" }}>
          <div>
            <h2 className="text-sm font-bold text-[var(--st-ink)]">Assign users</h2>
            <p className="mt-1 text-xs" style={{ color: "var(--st-muted)" }}>{device.name || device.imei} · {selected.length} selected</p>
          </div>
          <button type="button" onClick={onClose} className="flex h-8 w-8 items-center justify-center rounded-lg hover:bg-[var(--st-soft)]" aria-label="Close"><FiX size={15} /></button>
        </div>
        <div className="p-5">
          <div className="relative mb-3">
            <FiSearch className="absolute left-3 top-1/2 -translate-y-1/2" size={14} style={{ color: "var(--st-muted)" }} />
            <input value={query} onChange={event => setQuery(event.target.value)} placeholder="Search users" className="h-10 w-full rounded-xl pl-9 pr-3 text-sm text-[var(--st-ink)] outline-none" style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }} />
          </div>
          <div className="max-h-72 space-y-1 overflow-y-auto">
            {visibleUsers.map(user => {
              const checked = selected.includes(user.id);
              return (
                <label key={user.id} className="flex cursor-pointer items-center gap-3 rounded-xl px-3 py-2.5 hover:bg-[var(--st-soft)]">
                  <input type="checkbox" checked={checked} onChange={() => toggle(user.id)} className="h-4 w-4 accent-orange-500" />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-xs font-semibold text-[var(--st-ink)]">{user.displayName}</span>
                    <span className="block truncate text-[10px]" style={{ color: "var(--st-muted)" }}>{user.email}</span>
                  </span>
                </label>
              );
            })}
            {visibleUsers.length === 0 && <p className="py-8 text-center text-xs" style={{ color: "var(--st-muted)" }}>No users found.</p>}
          </div>
          <div className="mt-5 flex gap-3">
            <button type="button" onClick={onClose} className="h-10 flex-1 rounded-xl text-sm font-semibold" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>Cancel</button>
            <button type="button" disabled={saving} onClick={() => onSave(selected)} className="h-10 flex-1 rounded-xl text-sm font-bold text-[var(--st-ink)] disabled:opacity-50" style={{ background: "var(--st-amber)" }}>{saving ? "Saving…" : "Save access"}</button>
          </div>
        </div>
      </div>
    </Modal>
  );
}

export default function DeviceManagerPage() {
  const [askConfirm, confirmDialog] = useConfirm();
  const [devices, setDevices] = useState<DeviceEx[]>([]);
  const [orgs, setOrgs] = useState<{ id: string; name: string }[]>([]);
  const [users, setUsers] = useState<{ id: string; displayName: string; email: string }[]>([]);
  const [loading, setLoading] = useState(true);
  const [apiAvailable, setApiAvailable] = useState(false);
  const [search, setSearch] = useState("");
  const [filterStatus, setFilterStatus] = useState("All");
  const [showModal, setShowModal] = useState(false);
  const [editingDevice, setEditingDevice] = useState<DeviceEx | null>(null);
  const [userAssignmentDevice, setUserAssignmentDevice] = useState<DeviceEx | null>(null);
  const [assigningId, setAssigningId] = useState<string | null>(null);
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [checkingId, setCheckingId] = useState<string | null>(null);
  const wsRef = useRef<WebSocket | null>(null);

  async function loadDevices() {
    setLoading(true);
    try {
      const [dRes, oRes, uRes] = await Promise.allSettled([
        fetch("/api/admin/devices?size=500"),
        fetch("/api/admin/organisations?size=100"),
        fetch("/api/admin/users?size=200"),
      ]);
      if (dRes.status === "fulfilled" && dRes.value.ok) {
        const data = await dRes.value.json();
        const list = data?.content ?? data ?? [];
        setDevices(Array.isArray(list) ? list.map(fromApiDto) : []);
        setApiAvailable(true);
      }
      if (oRes.status === "fulfilled" && oRes.value.ok) {
        const data = await oRes.value.json();
        setOrgs((data?.content ?? data ?? []).map((o: { id: string; name: string }) => ({ id: o.id, name: o.name })));
      }
      if (uRes.status === "fulfilled" && uRes.value.ok) {
        const data = await uRes.value.json();
        setUsers((data?.content ?? data ?? []).map((u: { id: string; displayName: string; email: string }) => ({ id: u.id, displayName: u.displayName, email: u.email })));
      }
    } catch {
      // silently stay empty
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => { const initial = window.setTimeout(() => { void loadDevices(); }, 0); return () => window.clearTimeout(initial); }, []);

  // WebSocket subscription — live activation status updates
  useEffect(() => {
    if (process.env.NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED === "false") return;
    let closed = false;
    const apiBase = process.env.NEXT_PUBLIC_API_BASE_URL;
    const wsBase = apiBase
      ? apiBase.replace(/^http/, "ws")
      : `${window.location.protocol === "https:" ? "wss" : "ws"}://${window.location.host}`;
    const wsUrl = `${wsBase}/ws/websocket`;
    let sock: WebSocket;
    let stompBuffer = "";
    try {
      sock = new WebSocket(wsUrl);
      wsRef.current = sock;
      sock.onopen = async () => {
        try {
          const ticket = await realtimeTicket(true);
          if (!closed && sock.readyState === WebSocket.OPEN)
            sock.send(`CONNECT\naccept-version:1.2\nheart-beat:0,0\nauthorization:Bearer ${ticket}\n\n\0`);
        } catch { sock.close(); }
      };
      sock.onmessage = (evt) => {
        stompBuffer += evt.data;
        if (stompBuffer.includes("CONNECTED")) {
          sock.send("SUBSCRIBE\nid:sub-activation\ndestination:/topic/admin/device-activation\n\n\0");
          stompBuffer = "";
        }
        // Parse MESSAGE frames
        const msgMatch = stompBuffer.match(/MESSAGE[\s\S]*?\n\n([\s\S]*?)\0/);
        if (msgMatch) {
          try {
            const event = JSON.parse(msgMatch[1]);
            if (event?.imei && event?.activationStatus) {
              setDevices(prev => prev.map(d =>
                d.imei === event.imei
                  ? { ...d, activationStatus: event.activationStatus }
                  : d
              ));
            }
          } catch { /* ignore malformed */ }
          stompBuffer = "";
        }
      };
      sock.onerror = () => { /* silently ignore if WS unavailable */ };
    } catch { /* silently ignore */ }
    return () => { closed = true; wsRef.current?.close(); };
  }, []);

  const handleCheckNow = useCallback(async (imei: string) => {
    setCheckingId(imei);
    try {
      await fetch(`/api/admin/devices/${imei}/check`, { method: "POST" });
      setDevices(prev => prev.map(d =>
        d.imei === imei ? { ...d, activationStatus: "PENDING" } : d
      ));
    } finally {
      setCheckingId(null);
    }
  }, []);

  const filtered = devices.filter(d => {
    const q = search.toLowerCase();
    const matchSearch = d.imei.includes(q) || d.vehicle.toLowerCase().includes(q) || d.orgName.toLowerCase().includes(q);
    const matchStatus = filterStatus === "All" || d.status === filterStatus;
    return matchSearch && matchStatus;
  });

  function handleSuccess(_newDevices: Device[]) {
    if (apiAvailable) {
      loadDevices();
    } else {
      const extended: DeviceEx[] = _newDevices.map(d => ({
        ...d,
        assignedUserIds: [],
        assignedUserNames: [],
        activationStatus: "UNACTIVATED",
        activationAttempts: 0,
        serverConfigured: false,
        apnConfigured: false,
      }));
      setDevices(prev => [...extended, ...prev]);
    }
  }

  async function handleDeviceUpdated() {
    setEditingDevice(null);
    await loadDevices();
  }

  async function handleDelete(id: string) {
    if (!(await askConfirm({ title: "Archive device", message: "Archive this device? It leaves the live fleet and frees its licence and IMEI; its tracking history is kept.", confirmLabel: "Archive device" }))) return;
    if (apiAvailable) {
      await fetch(`/api/admin/devices/${id}`, { method: "DELETE" });
      setDevices(prev => prev.filter(d => d.id !== id));
    } else {
      setDevices(prev => prev.filter(d => d.id !== id));
    }
  }

  async function handleUnassign(id: string) {
    if (apiAvailable) {
      setAssigningId(id);
      try {
        const res = await fetch(`/api/admin/devices/${id}`, {
          method: "PATCH",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({}),
        });
        if (res.ok) await loadDevices();
      } finally {
        setAssigningId(null);
      }
    } else {
      setDevices(prev => prev.map(d => d.id === id ? { ...d, orgId: null, orgName: "—", vehicle: "—", status: "Unassigned" } : d));
    }
  }

  async function handleAssign(id: string, orgId: string) {
    if (apiAvailable) {
      setAssigningId(id);
      try {
        const res = await fetch(`/api/admin/devices/${id}`, {
          method: "PATCH",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ organisationId: orgId }),
        });
        if (res.ok) await loadDevices();
      } finally {
        setAssigningId(null);
      }
    }
  }

  async function handleAssignUsers(id: string, userIds: string[]) {
    if (apiAvailable) {
      setAssigningId(id);
      try {
        const res = await fetch(`/api/admin/devices/${id}`, {
          method: "PATCH",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ userIds }),
        });
        if (!res.ok) throw new Error("Could not update user access");
        await loadDevices();
        setUserAssignmentDevice(null);
      } finally {
        setAssigningId(null);
      }
    }
  }

  return (
    <div className="space-y-4">
      {confirmDialog}
      {showModal && (
        <AddDeviceModal
          onClose={() => setShowModal(false)}
          onSuccess={(d) => { handleSuccess(d); setShowModal(false); }}
          orgs={orgs}
          users={users}
          devices={devices}
        />
      )}
      {editingDevice && (
        <EditDeviceModal
          device={editingDevice}
          devices={devices}
          onClose={() => setEditingDevice(null)}
          onSuccess={handleDeviceUpdated}
        />
      )}
      {userAssignmentDevice && (
        <UserAssignmentModal
          device={userAssignmentDevice}
          users={users}
          saving={assigningId === userAssignmentDevice.id}
          onClose={() => setUserAssignmentDevice(null)}
          onSave={(userIds) => handleAssignUsers(userAssignmentDevice.id, userIds)}
        />
      )}

      {/* Toolbar */}
      <div className="flex flex-wrap items-center gap-3">
        <div className="relative flex-1 min-w-[200px]">
          <FiSearch size={13} className="absolute left-3 top-1/2 -translate-y-1/2" style={{ color: "var(--st-muted)" }} />
          <input
            placeholder="Search by IMEI, vehicle, org…"
            value={search}
            onChange={e => setSearch(e.target.value)}
            className="w-full pl-9 pr-4 h-9 rounded-xl text-sm text-[var(--st-ink)] outline-none"
            style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }}
          />
        </div>
        {["All", "Online", "Offline", "Unassigned"].map(s => (
          <button key={s} onClick={() => setFilterStatus(s)}
            className="h-9 px-3 rounded-xl text-xs font-semibold transition-colors"
            style={{ background: filterStatus === s ? "var(--st-surface)" : "var(--st-soft)", color: filterStatus === s ? "var(--st-surface)" : "var(--st-muted)" }}>
            {s}
          </button>
        ))}

        {/* Stats pills + API indicator */}
        <div className="flex gap-2 ml-auto items-center">
          <span className="hidden sm:flex items-center gap-1 text-[10px] px-2 h-6 rounded-lg font-semibold"
            style={{ background: apiAvailable ? "color-mix(in srgb, var(--st-green) 10%, transparent)" : "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: apiAvailable ? "var(--st-green)" : "var(--st-amber)" }}>
            <span className="w-1.5 h-1.5 rounded-full" style={{ background: apiAvailable ? "var(--st-green)" : "var(--st-amber)" }} />
            {apiAvailable ? "Live" : "Demo"}
          </span>
          {[
            { label: "Online", color: "var(--st-green)" },
            { label: "Offline", color: "var(--st-muted)" },
            { label: "Unassigned", color: "var(--st-amber)" },
          ].map(({ label, color }) => (
            <span key={label} className="hidden sm:flex items-center gap-1.5 text-[10px] font-semibold px-2 h-7 rounded-lg" style={{ background: "var(--st-soft)", color }}>
              <span className="w-1.5 h-1.5 rounded-full" style={{ background: color }} />
              {devices.filter(d => d.status === label).length} {label}
            </span>
          ))}
          <button onClick={loadDevices} title="Refresh"
            className="w-8 h-8 rounded-xl flex items-center justify-center hover:bg-[var(--st-soft)]"
            style={{ color: "var(--st-muted)" }}>
            <FiRefreshCw size={13} className={loading ? "animate-spin" : ""} />
          </button>
        </div>

        <button onClick={() => setShowModal(true)}
          className="flex items-center gap-2 h-9 px-4 rounded-xl text-xs font-bold text-[var(--st-ink)]"
          style={{ background: "var(--st-amber)" }}>
          <FiPlus size={13} /> Add Device(s)
        </button>
      </div>

      {/* Table */}
      <div className="rounded-2xl overflow-hidden" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)" }}>
        <div className="st-table-scroll" role="region" aria-label="Records table" tabIndex={0}>
          <table className="st-table">
            <thead>
              <tr style={{ borderBottom: "1px solid var(--st-line)", color: "var(--st-muted)" }}>
                {["IMEI", "Type", "Firmware", "Assigned Vehicle", "Organisation", "Users", "Activation", "Status", "Actions"].map(h => (
                  <th key={h} className={h === "Actions" ? "st-row-actions-heading" : "text-left px-4 py-3 font-semibold whitespace-nowrap"}>{h}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {filtered.length === 0 ? (
                <tr>
                  <td colSpan={9} className="px-4 py-8 text-center text-xs" style={{ color: "var(--st-muted)" }}>
                    No devices match your search.
                  </td>
                </tr>
              ) : filtered.map(d => {
                const sc = STATUS_COLORS[d.status] ?? STATUS_COLORS.Offline;
                const ac = ACTIVATION_COLORS[d.activationStatus] ?? ACTIVATION_COLORS.UNACTIVATED;
                const isExpanded = expandedId === d.id;
                return (
                  <>
                  <tr key={d.id} className="hover:bg-white/[0.03] transition-colors" style={{ borderBottom: isExpanded ? "none" : "1px solid var(--st-line)" }}>
                    <td className="px-4 py-3 font-mono text-[var(--st-ink)]">{d.imei}</td>
                    <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>{d.type}</td>
                    <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>{d.firmware}</td>
                    <td className="px-4 py-3 text-[var(--st-ink)]">{d.vehicle}</td>
                    <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>{d.orgName}</td>
                    <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>
                      <span title={d.assignedUserNames.join(", ")}>{d.assignedUserNames.length ? `${d.assignedUserNames.slice(0, 2).join(", ")}${d.assignedUserNames.length > 2 ? ` +${d.assignedUserNames.length - 2}` : ""}` : "—"}</span>
                    </td>
                    <td className="px-4 py-3">
                      <span
                        className={`inline-flex items-center h-5 px-2 rounded text-[10px] font-bold gap-1${ac.pulse ? " animate-pulse" : ""}`}
                        style={{ background: ac.bg, color: ac.color }}>
                        {ac.label}
                      </span>
                    </td>
                    <td className="px-4 py-3">
                      <span className="inline-flex items-center h-5 px-2 rounded text-[10px] font-bold" style={{ background: sc.bg, color: sc.color }}>
                        {d.status}
                      </span>
                    </td>
                    <td className="st-row-actions-cell">
                      <RowActions label={d.name || d.imei} items={[
                        { label: "Edit device", onClick: () => setEditingDevice(d) },
                        { label: "Assign account", disabled: assigningId === d.id, onClick: () => setExpandedId(d.id) },
                        { label: "Manage user access", disabled: assigningId === d.id, onClick: () => setUserAssignmentDevice(d) },
                        { label: isExpanded ? "Collapse details" : "View details", onClick: () => setExpandedId(isExpanded ? null : d.id) },
                        { label: "Check activation now", disabled: checkingId === d.imei || d.activationStatus === "PENDING", onClick: () => { void handleCheckNow(d.imei); } },
                        ...((d.orgId || d.ownerId || d.assignedUserIds.length > 0) ? [{ label: "Unassign", disabled: assigningId === d.id, onClick: () => { void handleUnassign(d.id); } }] : []),
                        { label: "Archive device", destructive: true, onClick: () => { void handleDelete(d.id); } },
                      ]} />
                    </td>
                  </tr>
                  {isExpanded && (
                    <tr key={`${d.id}-detail`} style={{ borderBottom: "1px solid var(--st-line)" }}>
                      <td colSpan={9} className="px-6 pb-4 pt-1">
                        <div className="rounded-xl p-4 grid grid-cols-2 sm:grid-cols-4 gap-4 text-[11px]" style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }}>
                          <label className="st-field col-span-2 sm:col-span-4"><span>Assign account</span>
                            <select className="st-input" disabled={assigningId === d.id} value={d.orgId ?? ""} onChange={event => { if (event.target.value) void handleAssign(d.id, event.target.value); }}>
                              <option value="">Choose an account</option>{orgs.map(org => <option key={org.id} value={org.id}>{org.name}</option>)}
                            </select>
                          </label>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">SIM Number</div>
                            <div className="text-[var(--st-ink)] font-mono">{d.simNumber ?? "—"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Manufacturer</div>
                            <div className="text-[var(--st-ink)]">{d.manufacturer ?? "—"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Server Configured</div>
                            <div style={{ color: d.serverConfigured ? "var(--st-green)" : "var(--st-red)" }} className="font-bold">{d.serverConfigured ? "Yes" : "No"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">APN Configured</div>
                            <div style={{ color: d.apnConfigured ? "var(--st-green)" : "var(--st-red)" }} className="font-bold">{d.apnConfigured ? "Yes" : "No"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Last Checked</div>
                            <div className="text-[var(--st-ink)]">{d.activationAttemptedAt ? new Date(d.activationAttemptedAt).toLocaleString() : "Never"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Confirmed Live</div>
                            <div className="text-[var(--st-ink)]">{d.activationConfirmedAt ? new Date(d.activationConfirmedAt).toLocaleString() : "—"}</div>
                          </div>
                          <div>
                            <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Retry Attempts</div>
                            <div className="text-[var(--st-ink)]">{d.activationAttempts}</div>
                          </div>
                          {d.lastSmsReply && (
                            <div className="col-span-2 sm:col-span-4">
                              <div style={{ color: "var(--st-muted)" }} className="mb-0.5 font-semibold">Last SMS Reply</div>
                              <div className="font-mono text-[10px] px-2 py-1.5 rounded-lg break-all" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>{d.lastSmsReply}</div>
                            </div>
                          )}
                        </div>
                      </td>
                    </tr>
                  )}
                  </>
                );
              })}
            </tbody>
          </table>
        </div>
        <div className="px-4 py-3 text-xs flex items-center justify-between" style={{ color: "var(--st-muted)", borderTop: "1px solid var(--st-line)" }}>
          <span>{filtered.length} of {devices.length} devices</span>
          <span className="flex gap-3">
            <span>{devices.filter(d => d.status === "Unassigned").length} unassigned</span>
            <span style={{ color: "var(--st-green)" }}>{devices.filter(d => d.activationStatus === "ACTIVE").length} live</span>
            <span style={{ color: "var(--st-amber)" }}>{devices.filter(d => d.activationStatus === "PENDING").length} checking</span>
            <span style={{ color: "var(--st-red)" }}>{devices.filter(d => d.activationStatus === "UNREACHABLE").length} unreachable</span>
          </span>
        </div>
      </div>
    </div>
  );
}
