"use client";
import { useEffect, useState, type FormEvent } from "react";
import PageHeader from "./PageHeader";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import PeriodPicker, { periodFor, type Period } from "./PeriodPicker";
import Modal from "./Modal";
import { geoRequest } from "./geo";
import styles from "./RegistrationForms.module.css";
type Event = { id: string; vehicle: string; time: string; type: string; status: string; detectedLiters: number; confirmedLiters: number | null; beforeLiters: number; afterLiters: number; reason: string };
export default function FuelEventsWorkspace({ drains = false }: { drains?: boolean }) {
  const { account, scope } = useWorkspace();
  return <Events key={JSON.stringify([account.id, account.moduleAccess, scope, drains])} drains={drains} />;
}
function Events({ drains }: { drains: boolean }) {
  const { account, scope } = useWorkspace(), [period, setPeriod] = useState<Period>(() => periodFor("7d"));
  const [rows, setRows] = useState<Event[]>([]), [status, setStatus] = useState(""), [error, setError] = useState(""), [loading, setLoading] = useState(true), [revision, setRevision] = useState(0);
  const [review, setReview] = useState<Event | null>(null), [decision, setDecision] = useState("FALSE"), [reason, setReason] = useState(""), [busy, setBusy] = useState(false);
  const canEdit = canManageDevices(account) && (account.roles.includes("SUPER_ADMIN") || account.moduleAccess?.fuel === "WRITE");
  useEffect(() => {
    const controller = new AbortController(), params = new URLSearchParams({ from: period.from, to: period.to }); scope?.forEach(id => params.append("organisationId", id));
    const timer = window.setTimeout(() => {
      setLoading(true); setError("");
      if (scope?.length === 0) { setRows([]); setLoading(false); return; }
      fetch(`/api/fuel/events?${params}`, { signal: controller.signal, cache: "no-store" }).then(async response => { const body = await response.json(); if (!response.ok) throw Error(body.message ?? "Fuel events could not be loaded"); return body; })
        .then(body => { if (!controller.signal.aborted) setRows(body); }).catch(cause => { if (!controller.signal.aborted) { setRows([]); setError(cause.message); } }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 0);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [period, scope, revision]);
  const shown = rows.filter(row => row.type === (drains ? "DRAIN" : "REFUEL") && (!status || row.status === status));
  async function save(event: FormEvent) {
    event.preventDefault(); if (!review || busy) return; setBusy(true); setError("");
    try { await geoRequest(`/api/fuel/events/${encodeURIComponent(review.id)}/review`, "PUT", { status: decision, reason }); setReview(null); setRevision(value => value + 1); }
    catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  return <><PageHeader page={pageById(drains ? "drains" : "refuels")!} onRefresh={() => setRevision(value => value + 1)} />
    <section className="st-card st-card-body"><p>Events start pending. Confirmed totals include corroborated or reviewed events. Marking an event false preserves its evidence and review history and excludes it from confirmed totals and subsequent report calculations.</p><div className="st-table-tools"><PeriodPicker value={period} onChange={setPeriod} /><label className="st-muted">Review status <select className="st-input" value={status} onChange={event => setStatus(event.target.value)}><option value="">All statuses</option><option value="PENDING">Pending</option><option value="CONFIRMED">Confirmed</option><option value="FALSE">False</option></select></label></div>
      {error && <p className="st-error" role="alert">{error}</p>}
      <div className="overflow-x-auto"><table className="st-table"><thead><tr><th>Vehicle / time</th><th>Status</th><th>Detected (L)</th><th>Confirmed (L)</th><th>Evidence</th>{canEdit && <th>Review</th>}</tr></thead><tbody>{shown.map(row => <tr key={row.id}><td><strong>{row.vehicle}</strong><br /><small>{new Date(row.time).toLocaleString()}</small></td><td>{row.status}</td><td>{row.detectedLiters.toFixed(1)}</td><td>{row.confirmedLiters == null ? "—" : row.confirmedLiters.toFixed(1)}</td><td>{row.reason}<br /><small>{row.beforeLiters.toFixed(1)} → {row.afterLiters.toFixed(1)} L</small></td>{canEdit && <td><button className="st-button st-small" onClick={() => { setReview(row); setReason(""); setDecision(row.status === "FALSE" ? "CONFIRMED" : "FALSE"); }}>Review</button></td>}</tr>)}</tbody></table></div>
      {loading ? <p role="status">Loading events…</p> : !shown.length && <p>No events match this period and status.</p>}
      <p className="st-muted">A drain does not establish theft. Missing follow-up readings keep a candidate pending. Reports and exports are available in Fuel reports.</p>
    </section>
    {review && <Modal title="Review fuel event" onClose={() => { if (!busy) setReview(null); }} busy={busy} className={styles.shell}><form onSubmit={save}><header><h2>Review fuel event</h2><button type="button" className="st-icon-button" disabled={busy} onClick={() => setReview(null)} aria-label="Close review">×</button></header><div className={styles.body}>{error && <p className="st-error" role="alert">{error}</p>}<p>{review.vehicle} · {review.detectedLiters.toFixed(1)} L · {review.status}</p><label>Decision<select value={decision} disabled={busy} onChange={event => setDecision(event.target.value)}><option value="FALSE">False event — exclude from confirmed totals</option><option value="CONFIRMED">Confirmed — include in confirmed totals</option></select></label><label>Review reason<textarea required maxLength={500} rows={4} value={reason} disabled={busy} onChange={event => setReason(event.target.value)} /></label><small>Your decision, reason and review time are retained. Messages already delivered cannot be recalled.</small></div><footer><button type="button" className="st-button" disabled={busy} onClick={() => setReview(null)}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save review"}</button></footer></form></Modal>}
  </>;
}
