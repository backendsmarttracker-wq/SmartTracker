"use client";

import { useState, useEffect } from "react";
import VideoOperationsPanel from "@/components/signature/VideoOperationsPanel";
import {
  BarChart, Bar, PieChart, Pie, Cell,
  XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, Legend,
} from "recharts";
import type { Accent } from "@/components/signature/accent";
import { FiUsers, FiAlertTriangle, FiCpu, FiActivity, FiRefreshCw } from "react-icons/fi";

const TOOLTIP_STYLE = { background: "var(--st-surface)", border: "1px solid var(--st-line)", borderRadius: 8, color: "var(--st-ink)", fontSize: 12 };

function StatCard({ icon: Icon, label, value, sub, accent, loading }: {
  icon: React.ElementType; label: string; value: string; sub: string; accent: Accent; loading?: boolean;
}) {
  return (
    <div className="st-kpi-card" data-accent={accent}>
      <span className="st-kpi-card-icon" aria-hidden="true"><Icon size={17} /></span>
      <span className="st-kpi-card-text">
        <small>{label}</small>
        <strong aria-label={loading ? "Loading count" : undefined}>{loading ? "…" : value}</strong>
        <em>{sub}</em>
      </span>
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
  return <span className="inline-flex items-center h-5 px-2 rounded text-xs font-semibold" style={{ background: s.bg, color: s.color }}>{status}</span>;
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
  return <span className="inline-flex items-center h-5 px-2 rounded text-xs font-semibold" style={{ background: s.bg, color: s.color }}>{severity}</span>;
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
  const [refresh, setRefresh] = useState(0);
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
  const severityColors: Record<string, string> = { CRITICAL: "var(--st-red)", HIGH: "color-mix(in srgb, var(--st-amber) 50%, var(--st-red))", MEDIUM: "var(--st-amber)", LOW: "var(--st-blue)", WARNING: "var(--st-amber)", INFO: "var(--st-green)", High: "var(--st-amber)", Medium: "var(--st-amber)", Low: "var(--st-green)", Critical: "var(--st-red)" };
  const alertSeverityData = Object.entries(severityMap).map(([name, value]) => ({ name, value, color: severityColors[name] ?? "var(--st-muted)" }));

  const recentOrgs = [...orgs].sort((a, b) => (b.createdAt ?? "").localeCompare(a.createdAt ?? "")).slice(0, 5);

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between">
        <h1 className="sr-only">Platform overview</h1>
        <p className="m-0 text-xs" style={{ color: "var(--st-muted)" }}>Last refreshed: {lastRefresh.toLocaleTimeString()}</p>
        <button onClick={() => { setRefresh((value) => value + 1); void load(); }} className="st-button">
          <FiRefreshCw size={12} className={loading ? "animate-spin" : ""} /> Refresh
        </button>
      </div>

      {/* Stat cards */}
      <div className="st-kpi-strip">
        <StatCard icon={FiUsers}         label="Accounts"        value={String(stats?.totalOrgs ?? "—")}    sub={`${stats?.activeOrgs ?? "—"} active`}              accent="green"  loading={loading} />
        <StatCard icon={FiCpu}           label="Devices"         value={String(stats?.totalDevices ?? "—")} sub={`${stats?.onlineDevices ?? "—"} online`}           accent="blue"  loading={loading} />
        <StatCard icon={FiUsers}         label="Users"           value={String(stats?.totalUsers ?? "—")}   sub="Platform-wide"                                     accent="violet"  loading={loading} />
        <StatCard icon={FiAlertTriangle} label="Total alerts"    value={String(stats?.totalAlerts ?? "—")}  sub={`${stats?.unackedAlerts ?? "—"} unacknowledged`}   accent="red"  loading={loading} />
        <StatCard icon={FiActivity}      label="Accounts with devices" value={String(stats?.orgsWithDevices ?? vehiclesPerOrg.length)}      sub="Have active devices"                               accent="violet"  loading={loading} />
      </div>

      {/* Charts row */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        {/* Devices per org */}
        <div className="st-card st-card-body">
          <h2 className="m-0 mb-3 text-sm font-semibold text-[var(--st-ink)]">Devices per account (top 8)</h2>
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
                <Tooltip cursor={{ fill: "var(--st-soft)" }} itemStyle={{ color: "var(--st-ink)" }} contentStyle={TOOLTIP_STYLE} />
                <Bar dataKey="devices" fill="var(--st-blue)" radius={[0, 4, 4, 0]} barSize={18} />
              </BarChart>
            </ResponsiveContainer>
          )}
        </div>

        {/* Alert severity donut */}
        <div className="st-card st-card-body">
          <h2 className="m-0 mb-3 text-sm font-semibold text-[var(--st-ink)]">Alert severity breakdown</h2>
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
                <Tooltip itemStyle={{ color: "var(--st-ink)" }} contentStyle={TOOLTIP_STYLE} />
                <Legend formatter={(v) => <span style={{ color: "var(--st-muted)", fontSize: 11 }}>{v}</span>} />
              </PieChart>
            </ResponsiveContainer>
          )}
        </div>

        <VideoOperationsPanel refresh={refresh} />
      </div>

      {/* Recent activity */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* Recent orgs */}
        <div className="st-card st-card-body">
          <h2 className="m-0 mb-3 text-sm font-semibold text-[var(--st-ink)]">Recent accounts</h2>
          {loading ? (
            <div className="space-y-3">{[...Array(4)].map((_, i) => <div key={i} className="h-8 rounded-lg animate-pulse" style={{ background: "var(--st-soft)" }} />)}</div>
          ) : recentOrgs.length === 0 ? (
            <p className="text-xs text-center py-6" style={{ color: "var(--st-muted)" }}>No organisations yet</p>
          ) : (
            <div>
              {recentOrgs.map((o) => (
                <div key={o.id} className="flex items-center gap-3 py-2" style={{ borderBottom: "1px solid var(--st-line)" }}>
                  <div className="flex-1 min-w-0">
                    <div className="text-xs font-semibold text-[var(--st-ink)] truncate">{o.name}</div>
                    <div className="text-xs" style={{ color: "var(--st-muted)" }}>Created {o.createdAt ? new Date(o.createdAt).toLocaleDateString() : "—"}</div>
                  </div>
                  <StatusBadge status={o.status ?? "Active"} />
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Recent alerts */}
        <div className="st-card st-card-body">
          <h2 className="m-0 mb-3 text-sm font-semibold text-[var(--st-ink)]">Recent alerts</h2>
          {loading ? (
            <div className="space-y-3">{[...Array(5)].map((_, i) => <div key={i} className="h-10 rounded-lg animate-pulse" style={{ background: "var(--st-soft)" }} />)}</div>
          ) : alerts.length === 0 ? (
            <p className="text-xs text-center py-6" style={{ color: "var(--st-muted)" }}>No alerts recorded yet</p>
          ) : (
            <div>
              {alerts.slice(0, 5).map((a) => (
                <div key={a.id} className="flex items-center gap-3 py-2" style={{ borderBottom: "1px solid var(--st-line)" }}>
                  <SeverityDot severity={a.severity ?? a.alertType ?? "INFO"} />
                  <div className="flex-1 min-w-0">
                    <div className="text-xs font-semibold text-[var(--st-ink)] truncate">{String(a.alertType ?? a.type ?? "Alert").replaceAll("_", " ").toLowerCase().replace(/^./, (c: string) => c.toUpperCase())} — {a.deviceName ?? a.deviceImei ?? "Unknown vehicle"}</div>
                    <div className="text-xs truncate" style={{ color: "var(--st-muted)" }}>{a.alertTime ? new Date(a.alertTime).toLocaleString() : "—"}</div>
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
