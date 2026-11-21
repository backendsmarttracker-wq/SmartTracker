"use client";
import { useState, useEffect, useCallback } from "react";
import { useSearchParams } from "next/navigation";
import { useWorkspace } from "@/components/signature/WorkspaceContext";

type Driver = { id: string; displayName: string; email: string; scoreTotal?: number; scoreBand?: string; totalTripsScored?: number; };

const BAND_COLORS: Record<string, string> = { EXCELLENT: 'var(--st-green, #147638)', GOOD: 'var(--st-blue, #1d4ed8)', AVERAGE: 'var(--st-amber, #9a5405)', POOR: 'var(--st-red, #c22a31)' };

export default function DriverPerformancePage() {
  const [drivers, setDrivers] = useState<Driver[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const { scope } = useWorkspace();
  const highlight = useSearchParams().get("driver");
  const scopeKey = JSON.stringify(scope);

  // Highest scores first from the server (not the first 100 names), in the selected accounts.
  const load = useCallback(async () => {
    setLoading(true); setError("");
    const selected = JSON.parse(scopeKey) as string[] | null;
    if (selected?.length === 0) { setDrivers([]); setLoading(false); return; }
    const query = new URLSearchParams({ size: "100", sort: "scoreTotal,desc" });
    selected?.forEach((id) => query.append("organisationId", id));
    const r = await fetch(`/api/drivers?${query}`, { cache: "no-store" }).catch(() => null);
    if (r?.ok) { const d = await r.json(); setDrivers(Array.isArray(d) ? d : d?.content ?? []); }
    else setError("Driver scores could not be loaded.");
    setLoading(false);
  }, [scopeKey]);

  useEffect(() => { const timer = window.setTimeout(() => void load(), 0); return () => window.clearTimeout(timer); }, [load]);

  const sorted = [...drivers].sort((a, b) => (b.scoreTotal ?? 0) - (a.scoreTotal ?? 0));

  return (
    <div className="p-6 grid gap-6">
      <div className="rounded-3xl border border-divider bg-surface p-8">
        <div className="text-xs font-bold tracking-widest uppercase" style={{ color: 'var(--st-blue, #1d4ed8)' }}>Drivers</div>
        <h1 className="mt-2 text-2xl font-extrabold tracking-tight" style={{ color: 'var(--st-ink, #0f172a)' }}>Driver Performance</h1>
        <p className="mt-4 text-sm leading-6 text-muted">Monitor driving behaviour, safety scores, and performance trends across your fleet.</p>
      </div>
      <div className="rounded-3xl border border-divider bg-surface p-6">
        <div className="text-sm font-extrabold" style={{ color: 'var(--st-ink, #0f172a)' }}>Leaderboard</div>
        {loading ? (
          <div className="mt-6 text-center text-sm" style={{ color: 'var(--st-muted, #596b83)' }}>Loading…</div>
        ) : error ? (
          <div className="mt-6 text-center text-sm" role="alert" style={{ color: 'var(--st-red, #c22a31)' }}>{error}</div>
        ) : sorted.length === 0 ? (
          <div className="mt-6 flex flex-col items-center gap-3 py-10 text-center">
            <div className="w-12 h-12 rounded-full flex items-center justify-center" style={{ background: 'var(--st-blue-soft, #e8effd)' }}><span className="text-xl">📈</span></div>
            <div className="text-sm font-semibold" style={{ color: 'var(--st-ink, #0f172a)' }}>No performance data yet</div>
            <div className="text-xs max-w-xs" style={{ color: 'var(--st-muted, #596b83)' }}>Scores appear once drivers with the DRIVER role complete scored trips.</div>
          </div>
        ) : (
          <div className="mt-4 grid gap-3">
            {sorted.map((d, i) => (
              <div key={d.id} className="flex items-center gap-4 rounded-2xl border p-4" aria-current={d.id === highlight || undefined} style={{ borderColor: d.id === highlight ? 'var(--st-blue, #1d4ed8)' : 'var(--st-line, #e3e8f0)', background: d.id === highlight ? 'var(--st-blue-soft, #e8effd)' : 'var(--st-surface, #fff)' }}>
                <div className="w-8 h-8 rounded-full flex items-center justify-center text-xs font-extrabold flex-shrink-0" style={{ background: i === 0 ? '#FEF9C3' : 'var(--st-blue-soft, #e8effd)', color: i === 0 ? '#854D0E' : 'var(--st-ink, #0f172a)' }}>#{i + 1}</div>
                <div className="flex-1 min-w-0">
                  <div className="text-sm font-extrabold truncate" style={{ color: 'var(--st-ink, #0f172a)' }}>{d.displayName}</div>
                  <div className="mt-0.5 text-xs" style={{ color: 'var(--st-blue, #1d4ed8)' }}>{d.totalTripsScored ?? 0} trips scored</div>
                </div>
                <div className="flex items-center gap-2 flex-shrink-0">
                  {d.scoreBand && (
                    <div className="text-xs font-bold px-2 py-1 rounded-full" style={{ background: `color-mix(in srgb, ${BAND_COLORS[d.scoreBand] ?? 'var(--st-muted, #596b83)'} 14%, transparent)`, color: BAND_COLORS[d.scoreBand] ?? 'var(--st-muted, #596b83)' }}>{d.scoreBand}</div>
                  )}
                  <div className="text-lg font-extrabold" style={{ color: 'var(--st-ink, #0f172a)' }}>{Number(d.scoreTotal ?? 0).toFixed(0)}</div>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
