"use client";
import { useCallback, useEffect, useState } from "react";
import { FiActivity, FiCpu, FiDatabase, FiRefreshCw, FiUsers } from "react-icons/fi";
type Health = { status: string; database: string; devices: number; users: number; uptimeMs: number; checkedAt: string; smsProvider: string };
export default function SystemHealthPage() {
  const [data, setData] = useState<Health | null>(null), [loading, setLoading] = useState(true), [error, setError] = useState("");
  const load = useCallback(async () => {
    setLoading(true); setError("");
    try { const response = await fetch("/api/admin/health", { cache: "no-store" }); if (!response.ok) throw new Error("System health could not be loaded."); setData(await response.json()); }
    catch (failure) { setData(null); setError(failure instanceof Error ? failure.message : "System health unavailable."); }
    finally { setLoading(false); }
  }, []);
  useEffect(() => { const timer = setTimeout(() => void load(), 0); return () => clearTimeout(timer); }, [load]);
  const cards = [{ label: "API", value: data?.status ?? "Unknown", icon: FiActivity }, { label: "PostgreSQL", value: data?.database ?? "Unknown", icon: FiDatabase }, { label: "Devices", value: data?.devices?.toLocaleString() ?? "—", icon: FiCpu }, { label: "Users", value: data?.users?.toLocaleString() ?? "—", icon: FiUsers }];
  return <div className="st-form-stack"><div className="st-toolbar-right"><button className="st-button" disabled={loading} onClick={() => void load()}><FiRefreshCw />{loading ? "Checking…" : "Refresh health"}</button></div>{error && <p className="st-error" role="alert">{error}</p>}<div className="st-kpi-strip" style={{ "--kpi-count": 4 } as React.CSSProperties}>{cards.map(({ label, value, icon: Icon }) => <div key={label} className="st-kpi-card" data-accent="blue"><span className="st-kpi-card-icon"><Icon /></span><span className="st-kpi-card-text"><small>{label}</small><strong>{value}</strong></span></div>)}</div><div className="st-card st-card-body"><p>Uptime: {data ? `${Math.floor(data.uptimeMs / 3600000)} hours` : "Unavailable"}</p><p>SMS provider: {data?.smsProvider ?? "Unavailable"}</p><p>Last checked: {data?.checkedAt ? new Date(data.checkedAt).toLocaleString() : "Never"}</p></div></div>;
}
