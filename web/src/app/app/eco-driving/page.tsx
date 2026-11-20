export default function EcoDrivingPage() {
  return (
    <div className="grid gap-6">
      <div className="rounded-3xl border border-divider bg-surface p-8">
        <div className="text-xs font-bold tracking-widest uppercase" style={{ color: 'var(--st-blue, #1d4ed8)' }}>Analytics</div>
        <h1 className="mt-2 text-2xl font-extrabold tracking-tight" style={{ color: 'var(--st-ink, #0f172a)' }}>Eco-driving</h1>
        <p className="mt-4 text-sm leading-6 text-muted">Driver scoring, harsh events, and leaderboards — powered by real telemetry data.</p>
      </div>
      <div className="rounded-3xl border border-divider bg-surface p-6">
        <div className="text-sm font-extrabold" style={{ color: 'var(--st-ink, #0f172a)' }}>Scores &amp; Leaderboard</div>
        <div className="mt-6 flex flex-col items-center gap-3 py-10 text-center">
          <div className="w-12 h-12 rounded-full flex items-center justify-center" style={{ background: 'var(--st-blue-soft, #e8effd)' }}>
            <span className="text-xl">🌿</span>
          </div>
          <div className="text-sm font-semibold" style={{ color: 'var(--st-ink, #0f172a)' }}>No eco-driving data yet</div>
          <div className="text-xs max-w-xs" style={{ color: 'var(--st-muted, #596b83)' }}>Scores and leaderboards will appear automatically as your devices send driving telemetry.</div>
        </div>
      </div>
    </div>
  );
}
