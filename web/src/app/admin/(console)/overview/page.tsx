"use client";

import { useState, useEffect } from "react";
import VideoOperationsPanel from "@/components/signature/VideoOperationsPanel";
import {
  BarChart, Bar, PieChart, Pie, Cell,
  XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, Legend,
} from "recharts";
import { FiUsers, FiAlertTriangle, FiCpu, FiActivity, FiRefreshCw } from "react-icons/fi";

const TOOLTIP_STYLE = { background: "var(--st-surface)", border: "1px solid var(--st-line)", borderRadius: 8, color: "var(--st-ink)", fontSize: 12 };
const CARD_STYLE = { background: "var(--st-surface)", border: "1px solid var(--st-line)" };

function StatCard({ icon: Icon, label, value, sub, iconColor, loading }: {
  icon: React.ElementType; label: string; value: string; sub: string; iconColor: string; loading?: boolean;
}) {
  return (
    <div className="rounded-xl px-4 py-3 flex flex-col gap-1.5" style={CARD_STYLE}>
      <div className="flex items-center justify-between">
        <span className="text-xs font-medium" style={{ color: "var(--st-muted)" }}>{label}</span>
        <div className="w-7 h-7 rounded-lg flex items-center justify-center" style={{ background: `color-mix(in srgb, ${iconColor} 10%, transparent)` }}>
          <Icon size={15} style={{ color: iconColor }} />
        </div>
      </div>
      <div className="text-xl font-semibold leading-tight text-[var(--st-ink)]">
        {loading ? <span className="inline-block w-12 h-6 rounded animate-pulse" style={{ background: "var(--st-soft)" }} /> : value}
      </div>
      <div className="text-xs" style={{ color: "var(--st-muted)" }}>{sub}</div>
    </div>
  );
}

function StatusBadge({ status }: { status: string }) {
  const map: Record<string, { bg: string; color: string }> = {
    Active:    { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
    Trial:     { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
    Suspended: { bg: "color-mix(in srgb, var(--st-red) 10%, transparent)", color: "var(--st-red)" },
    Churned:   { bg: "var(--st-soft)", color: "var(--st-muted)" },
  };
  const s = map[status] ?? map.Churned;
  return <span className="inline-flex items-center h-5 px-2 rounded text-[10px] font-bold" style={{ background: s.bg, color: s.color }}>{status}</span>;
}

function SeverityDot({ severity }: { severity: string }) {
  const colors: Record<string, string> = { Low: "var(--st-green)", Medium: "var(--st-amber)", High: "var(--st-amber)", CRITICAL: "var(--st-red)", WARNING: "var(--st-amber)", INFO: "var(--st-green)" };
  return <div className="w-2 h-2 rounded-full flex-shrink-0" style={{ background: colors[severity] ?? "var(--st-muted)" }} />;
}

function SeverityBadge({ severity }: { severity: string }) {
  const map: Record<string, { bg: string; color: string }> = {
    Low: { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" }, Medium: { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" },
    High: { bg: "color-mix(in srgb, var(--st-amber) 8%, transparent)", color: "var(--st-amber)" }, Critical: { bg: "color-mix(in srgb, var(--st-red) 10%, transparent)", color: "var(--st-red)" },
    CRITICAL: { bg: "color-mix(in srgb, var(--st-red) 10%, transparent)", color: "var(--st-red)" }, WARNING: { bg: "color-mix(in srgb, var(--st-amber) 10%, transparent)", color: "var(--st-amber)" }, INFO: { bg: "color-mix(in srgb, var(--st-green) 10%, transparent)", color: "var(--st-green)" },
  };
  const s = map[severity] ?? { bg: "var(--st-soft)", color: "var(--st-muted)" };
  return <span className="inline-flex items-center h-5 px-2 rounded text-[10px] font-bold" style={{ background: s.bg, color: s.color }}>{severity}</span>;
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Stats = Record<string, any>;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type OrgRow = Record<string, any>;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AlertRow = Record<string, any>;

export default function AdminOverviewPage() {
  const [stats, setStats]   = useState<Stats | null>(null);
  const [orgs, setOrgs]     = useState<OrgRow[]>([]);
  const [alerts, setAlerts] = useState<AlertRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [lastRefresh, setLastRefresh] = useState<Date>(new Date());

  async function load() {
    setLoading(true);
    try {
      const [sRes, oRes, aRes] = await Promise.allSettled([
        fetch("/api/admin/stats"),
        fetch("/api/admin/organisations?size=100"),
        fetch("/api/admin/alerts?size=50"),
      ]);
      if (sRes.status === "fulfilled" && sRes.value.ok) setStats(await sRes.value.json());
      if (oRes.status === "fulfilled" && oRes.value.ok) {
        const d = await oRes.value.json();
        setOrgs(d?.content ?? d ?? []);
      }
      if (aRes.status === "fulfilled" && aRes.value.ok) {
        const d = await aRes.value.json();
        setAlerts(d?.content ?? d ?? []);
      }
    } finally {
      setLoading(false);
      setLastRefresh(new Date());
    }
  }

  useEffect(() => { const initial = window.setTimeout(() => { void load(); }, 0); return () => window.clearTimeout(initial); }, []);

  // Derive chart data from real orgs
  const vehiclesPerOrg = (Array.isArray(stats?.devicesPerOrganisation) ? stats.devicesPerOrganisation : [])
    .slice(0, 8)
    .map((o: OrgRow) => ({ name: String(o.name ?? "Account").split(" ").slice(0, 3).join(" "), devices: Number(o.devices ?? 0) }));

  // Alert severity breakdown from real alerts
  const severityMap: Record<string, number> = {};
  alerts.forEach(a => { const k = a.severity ?? a.alertType ?? "INFO"; severityMap[k] = (severityMap[k] ?? 0) + 1; });
  const severityColors: Record<string, string> = { CRITICAL: "var(--st-red)", HIGH: "#ea580c", MEDIUM: "var(--st-amber)", LOW: "var(--st-blue)", WARNING: "var(--st-amber)", INFO: "var(--st-green)", High: "var(--st-amber)", Medium: "var(--st-amber)", Low: "var(--st-green)", Critical: "var(--st-red)" };
  const alertSeverityData = Object.entries(severityMap).map(([name, value]) => ({ name, value, color: severityColors[name] ?? "var(--st-muted)" }));

  const recentOrgs = [...orgs].sort((a, b) => (b.createdAt ?? "").localeCompare(a.createdAt ?? "")).slice(0, 5);

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-base font-bold text-[var(--st-ink)]">Platform Overview</h1>
          <p className="text-xs mt-0.5" style={{ color: "var(--st-muted)" }}>Last refreshed: {lastRefresh.toLocaleTimeString()}</p>
        </div>
        <button onClick={load} className="flex items-center gap-2 h-8 px-3 rounded-xl text-xs font-semibold hover:bg-[var(--st-soft)] transition-colors" style={{ color: "var(--st-muted)" }}>
          <FiRefreshCw size={12} className={loading ? "animate-spin" : ""} /> Refresh
        </button>
      </div>

      {/* Stat cards */}
      <div className="grid grid-cols-2 gap-4 lg:grid-cols-3 xl:grid-cols-5">
        <StatCard icon={FiUsers}         label="Organisations"   value={String(stats?.totalOrgs ?? "—")}    sub={`${stats?.activeOrgs ?? "—"} active`}              iconColor="var(--st-green)"  loading={loading} />
        <StatCard icon={FiCpu}           label="Devices"         value={String(stats?.totalDevices ?? "—")} sub={`${stats?.onlineDevices ?? "—"} online`}           iconColor="var(--st-muted)"  loading={loading} />
        <StatCard icon={FiUsers}         label="Users"           value={String(stats?.totalUsers ?? "—")}   sub="Platform-wide"                                     iconColor="var(--st-amber)"  loading={loading} />
        <StatCard icon={FiAlertTriangle} label="Total Alerts"    value={String(stats?.totalAlerts ?? "—")}  sub={`${stats?.unackedAlerts ?? "—"} unacknowledged`}   iconColor="var(--st-red)"  loading={loading} />
        <StatCard icon={FiActivity}      label="Orgs w/ Devices" value={String(stats?.orgsWithDevices ?? vehiclesPerOrg.length)}      sub="Have active devices"                               iconColor="var(--st-amber)"  loading={loading} />
      </div>

      <VideoOperationsPanel />

      {/* Charts row */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* Devices per org */}
        <div className="rounded-2xl p-5" style={CARD_STYLE}>
          <div className="text-sm font-bold text-[var(--st-ink)] mb-4">Devices per Organisation (Top 8)</div>
          {vehiclesPerOrg.length === 0 ? (
            <div className="h-48 flex items-center justify-center text-xs" style={{ color: "var(--st-muted)" }}>
              {loading ? "Loading…" : "No device data yet"}
            </div>
          ) : (
            <ResponsiveContainer width="100%" height={200}>
              <BarChart data={vehiclesPerOrg} layout="vertical">
                <CartesianGrid strokeDasharray="3 3" stroke="var(--st-soft)" horizontal={false} />
                <XAxis type="number" tick={{ fill: "var(--st-muted)", fontSize: 11 }} axisLine={false} tickLine={false} allowDecimals={false} />
                <YAxis type="category" dataKey="name" tick={{ fill: "var(--st-muted)", fontSize: 10 }} axisLine={false} tickLine={false} width={90} />
                <Tooltip contentStyle={TOOLTIP_STYLE} />
                <Bar dataKey="devices" fill="var(--st-blue)" radius={[0, 4, 4, 0]} barSize={18} />
              </BarChart>
            </ResponsiveContainer>
          )}
        </div>

        {/* Alert severity donut */}
        <div className="rounded-2xl p-5" style={CARD_STYLE}>
          <div className="text-sm font-bold text-[var(--st-ink)] mb-4">Alert Severity Breakdown</div>
          {alertSeverityData.length === 0 ? (
            <div className="h-48 flex items-center justify-center text-xs" style={{ color: "var(--st-muted)" }}>
              {loading ? "Loading…" : "No alerts recorded"}
            </div>
          ) : (
            <ResponsiveContainer width="100%" height={200}>
              <PieChart>
                <Pie data={alertSeverityData} cx="50%" cy="50%" innerRadius={50} outerRadius={75} dataKey="value" paddingAngle={3}>
                  {alertSeverityData.map((entry, i) => <Cell key={i} fill={entry.color} />)}
                </Pie>
                <Tooltip contentStyle={TOOLTIP_STYLE} />
                <Legend formatter={(v) => <span style={{ color: "var(--st-muted)", fontSize: 11 }}>{v}</span>} />
              </PieChart>
            </ResponsiveContainer>
          )}
        </div>
      </div>

      {/* Bottom tables */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* Recent orgs */}
        <div className="rounded-2xl p-5" style={CARD_STYLE}>
          <div className="text-sm font-bold text-[var(--st-ink)] mb-4">Recent Organisations</div>
          {loading ? (
            <div className="space-y-3">{[...Array(4)].map((_, i) => <div key={i} className="h-8 rounded-lg animate-pulse" style={{ background: "var(--st-soft)" }} />)}</div>
          ) : recentOrgs.length === 0 ? (
            <p className="text-xs text-center py-6" style={{ color: "var(--st-muted)" }}>No organisations yet</p>
          ) : (
            <table className="st-table">
              <thead>
                <tr style={{ color: "var(--st-muted)" }}>
                  <th className="text-left pb-3 font-semibold">Name</th>
                  <th className="text-left pb-3 font-semibold">Status</th>
                  <th className="text-left pb-3 font-semibold">Created</th>
                </tr>
              </thead>
              <tbody className="divide-y" style={{ borderColor: "var(--st-soft)" }}>
                {recentOrgs.map((o) => (
                  <tr key={o.id}>
                    <td className="py-2.5 text-[var(--st-ink)] font-medium">{o.name}</td>
                    <td className="py-2.5"><StatusBadge status={o.status ?? "Active"} /></td>
                    <td className="py-2.5" style={{ color: "var(--st-muted)" }}>{o.createdAt ? new Date(o.createdAt).toLocaleDateString() : "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>

        {/* Recent alerts */}
        <div className="rounded-2xl p-5" style={CARD_STYLE}>
          <div className="text-sm font-bold text-[var(--st-ink)] mb-4">Recent Alerts</div>
          {loading ? (
            <div className="space-y-3">{[...Array(5)].map((_, i) => <div key={i} className="h-10 rounded-lg animate-pulse" style={{ background: "var(--st-soft)" }} />)}</div>
          ) : alerts.length === 0 ? (
            <p className="text-xs text-center py-6" style={{ color: "var(--st-muted)" }}>No alerts recorded yet</p>
          ) : (
            <div className="space-y-1">
              {alerts.slice(0, 8).map((a) => (
                <div key={a.id} className="flex items-center gap-3 py-2" style={{ borderBottom: "1px solid var(--st-line)" }}>
                  <SeverityDot severity={a.severity ?? a.alertType ?? "INFO"} />
                  <div className="flex-1 min-w-0">
                    <div className="text-xs font-semibold text-[var(--st-ink)] truncate">{String(a.alertType ?? a.type ?? "Alert").replaceAll("_", " ").toLowerCase().replace(/^./, (c: string) => c.toUpperCase())} — {a.deviceName ?? a.deviceImei ?? "Unknown vehicle"}</div>
                    <div className="text-[10px] truncate" style={{ color: "var(--st-muted)" }}>{a.alertTime ? new Date(a.alertTime).toLocaleString() : "—"}</div>
                  </div>
                  <SeverityBadge severity={a.severity ?? a.alertType ?? "INFO"} />
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
