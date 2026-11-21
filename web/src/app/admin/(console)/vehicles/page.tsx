"use client";

import { useState, useEffect, useMemo } from "react";
import { FiSearch, FiX, FiRefreshCw, FiCpu } from "react-icons/fi";

const STATUS_COLORS: Record<string, { bg: string; color: string }> = {
  Moving:     { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
  Idle:       { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
  Stopped:    { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
  Offline:    { bg: "var(--st-soft)", color: "var(--st-muted)" },
  Assigned:   { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
  Unassigned: { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
  Online:     { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
};

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type VehicleRow = Record<string, any>;

// Derive a "vehicle" view from an AdminDeviceDto
// eslint-disable-next-line @typescript-eslint/no-explicit-any
function toVehicle(d: any): VehicleRow {
  return {
    id: d.id,
    plate: d.vehiclePlate ?? d.imei ?? "—",
    orgId: d.organisationId ?? null,
    orgName: d.organisationName ?? "—",
    driver: d.ownerName ?? "—",
    status: d.status ?? "Offline",
    imei: d.imei ?? "—",
    deviceType: d.deviceType ?? "GPS Tracker",
    firmware: d.firmware ?? "—",
    lastSeen: d.createdAt ? new Date(d.createdAt).toLocaleDateString() : "—",
  };
}

export default function GlobalVehiclesPage() {
  const [devices, setDevices]   = useState<VehicleRow[]>([]);
  const [orgs, setOrgs]         = useState<{ id: string; name: string }[]>([]);
  const [loading, setLoading]   = useState(true);
  const [search, setSearch]     = useState("");
  const [filterOrg, setFilterOrg] = useState("All");
  const [filterStatus, setFilterStatus] = useState("All");
  const [selected, setSelected] = useState<VehicleRow | null>(null);

  async function load() {
    setLoading(true);
    try {
      const [dRes, oRes] = await Promise.allSettled([
        fetch("/api/admin/devices?size=500"),
        fetch("/api/admin/organisations?size=100"),
      ]);
      if (dRes.status === "fulfilled" && dRes.value.ok) {
        const data = await dRes.value.json();
        const list: VehicleRow[] = (data?.content ?? data ?? []).map(toVehicle);
        setDevices(list);
      }
      if (oRes.status === "fulfilled" && oRes.value.ok) {
        const data = await oRes.value.json();
        setOrgs((data?.content ?? data ?? []).map((o: { id: string; name: string }) => ({ id: o.id, name: o.name })));
      }
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => { const initial = window.setTimeout(() => { void load(); }, 0); return () => window.clearTimeout(initial); }, []);

  // Only show devices that have a vehicle plate ("assigned" vehicles)
  const vehicles = useMemo(() =>
    devices.filter(d => d.plate && d.plate !== d.imei && d.plate !== "—"),
  [devices]);

  const filtered = vehicles.filter(v => {
    const q = search.toLowerCase();
    const matchSearch = v.plate.toLowerCase().includes(q) || v.driver.toLowerCase().includes(q) || v.imei.includes(q) || v.orgName.toLowerCase().includes(q);
    const matchOrg = filterOrg === "All" || v.orgId === filterOrg;
    const matchStatus = filterStatus === "All" || v.status === filterStatus;
    return matchSearch && matchOrg && matchStatus;
  });

  return (
    <div className="flex gap-5 h-full">
      <div className="flex-1 min-w-0 space-y-4">
        {/* Toolbar */}
        <div className="flex flex-wrap gap-3">
          <div className="relative flex-1 min-w-[200px]">
            <FiSearch size={13} className="absolute left-3 top-1/2 -translate-y-1/2" style={{ color: "var(--st-muted)" }} />
            <input placeholder="Search by plate, driver, IMEI…" value={search} onChange={e => setSearch(e.target.value)}
              className="w-full pl-9 pr-4 h-9 rounded-xl text-sm text-[var(--st-ink)] outline-none"
              style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }} />
          </div>
          <select value={filterOrg} onChange={e => setFilterOrg(e.target.value)}
            className="h-9 px-3 rounded-xl text-xs text-[var(--st-ink)] outline-none"
            style={{ background: "var(--st-soft)", border: "1px solid var(--st-line)" }}>
            <option value="All">All Organisations</option>
            {orgs.map(o => <option key={o.id} value={o.id}>{o.name}</option>)}
          </select>
          {["All", "Assigned", "Online", "Offline", "Unassigned"].map(s => (
            <button key={s} onClick={() => setFilterStatus(s)}
              className="h-9 px-3 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap"
              style={{ background: filterStatus === s ? "var(--st-surface)" : "var(--st-soft)", color: filterStatus === s ? "var(--st-surface)" : "var(--st-muted)" }}>
              {s}
            </button>
          ))}
          <button onClick={load} className="w-8 h-8 rounded-xl flex items-center justify-center hover:bg-[var(--st-soft)]" style={{ color: "var(--st-muted)" }}>
            <FiRefreshCw size={13} className={loading ? "animate-spin" : ""} />
          </button>
        </div>

        {/* Table */}
        <div className="rounded-2xl overflow-hidden" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)" }}>
          <div className="st-table-scroll" role="region" aria-label="Records table" tabIndex={0}>
            <table className="st-table">
              <thead>
                <tr style={{ borderBottom: "1px solid var(--st-line)", color: "var(--st-muted)" }}>
                  {["Plate Number", "Organisation", "Driver", "Status", "IMEI", "Device Type", ""].map(h => (
                    <th key={h} className="text-left px-4 py-3 font-semibold whitespace-nowrap">{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {loading ? (
                  <tr><td colSpan={7} className="px-4 py-8 text-center" style={{ color: "var(--st-muted)" }}>Loading vehicles…</td></tr>
                ) : filtered.length === 0 ? (
                  <tr><td colSpan={7} className="px-4 py-8 text-center" style={{ color: "var(--st-muted)" }}>
                    {vehicles.length === 0 ? "No vehicles with assigned plates found" : "No vehicles match your filter"}
                  </td></tr>
                ) : filtered.map(v => {
                  const sc = STATUS_COLORS[v.status] ?? STATUS_COLORS.Offline;
                  return (
                    <tr key={v.id} className="hover:bg-white/[0.03] cursor-pointer transition-colors" style={{ borderBottom: "1px solid var(--st-line)" }}
                      onClick={() => setSelected(v)}>
                      <td className="px-4 py-3 text-[var(--st-ink)] font-semibold">{v.plate}</td>
                      <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>{v.orgName}</td>
                      <td className="px-4 py-3 text-[var(--st-ink)]">{v.driver}</td>
                      <td className="px-4 py-3">
                        <span className="inline-flex items-center h-5 px-2 rounded text-[10px] font-bold" style={{ background: sc.bg, color: sc.color }}>{v.status}</span>
                      </td>
                      <td className="px-4 py-3 font-mono" style={{ color: "var(--st-muted)" }}>{v.imei}</td>
                      <td className="px-4 py-3" style={{ color: "var(--st-muted)" }}>{v.deviceType}</td>
                      <td className="px-4 py-3">
                        <button className="text-[10px] font-semibold px-2 py-1 rounded" style={{ background: "var(--st-soft)", color: "var(--st-muted)" }}>Details</button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <div className="px-4 py-3 text-xs" style={{ color: "var(--st-muted)", borderTop: "1px solid var(--st-line)" }}>
            {filtered.length} of {vehicles.length} vehicles
          </div>
        </div>
      </div>

      {/* Slide-over panel */}
      {selected && (
        <div className="w-72 flex-shrink-0 rounded-2xl p-5 space-y-4" style={{ background: "var(--st-surface)", border: "1px solid var(--st-line)" }}>
          <div className="flex items-center justify-between">
            <div className="text-sm font-bold text-[var(--st-ink)]">{selected.plate}</div>
            <button onClick={() => setSelected(null)} style={{ color: "var(--st-muted)" }}><FiX size={15} /></button>
          </div>
          <div className="rounded-xl flex items-center justify-center gap-2 text-xs font-semibold"
            style={{ height: 100, background: "color-mix(in srgb, var(--st-muted) 40%, transparent)", border: "1px solid var(--st-line)", color: "var(--st-muted)" }}>
            <FiCpu size={16} />
            {selected.status} — {selected.deviceType}
          </div>
          <div className="space-y-2.5">
            {[
              { label: "Organisation", value: selected.orgName },
              { label: "Driver", value: selected.driver },
              { label: "Status", value: selected.status },
              { label: "IMEI", value: selected.imei },
              { label: "Device Type", value: selected.deviceType },
              { label: "Firmware", value: selected.firmware },
              { label: "Added", value: selected.lastSeen },
            ].map(r => (
              <div key={r.label} className="flex justify-between text-xs">
                <span style={{ color: "var(--st-muted)" }}>{r.label}</span>
                <span className="text-[var(--st-ink)] font-medium">{r.value}</span>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
