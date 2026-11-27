"use client";
import { useEffect, useState } from "react";
import { geoRequest } from "./geo";
export type GatewayStatus = { available: boolean; protocols: { id: string; label: string; port: number; transport: string }[]; connection: { enabled: boolean; last_success_at: string | null; last_error: string | null } | null };
export default function GatewayConnectionPanel({ deviceId, canEdit, onSaved }: { deviceId: string; canEdit: boolean; onSaved?: () => void }) {
  const [status, setStatus] = useState<GatewayStatus | null>(null), [protocol, setProtocol] = useState("teltonika");
  const [busy, setBusy] = useState(false), [error, setError] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    fetch(`/api/devices/${encodeURIComponent(deviceId)}/gateway`, { signal: controller.signal, cache: "no-store" })
      .then(async response => { const body = await response.json(); if (!response.ok) throw Error(body.message ?? "Tracking intake is unavailable"); return body; })
      .then(body => { if (!controller.signal.aborted) setStatus(body); }).catch(cause => { if (!controller.signal.aborted) setError(cause.message); });
    return () => controller.abort();
  }, [deviceId]);
  async function change(enabled: boolean) {
    setBusy(true); setError("");
    try { const body = await geoRequest(`/api/devices/${encodeURIComponent(deviceId)}/gateway`, "PUT", { enabled, protocol }); setStatus(body as GatewayStatus); onSaved?.(); }
    catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  const selected = status?.protocols.find(item => item.id === protocol);
  return <section className="st-card st-card-body" aria-label="Tracking intake">
    <h3>Tracking intake</h3>
    {error && <p className="st-error" role="alert">{error}</p>}
    {!status ? <p role="status">Loading intake status…</p> : <>
      <p><strong>{status.connection?.enabled ? "Traccar gateway selected" : "Native intake selected"}</strong></p>
      {!status.available && <p className="st-muted">General gateway ingestion needs operator activation before a tracker can be connected.</p>}
      {status.connection?.last_error && <p role="alert" className="st-error">History recovery needs attention. The intake worker reported {status.connection.last_error}.</p>}
      {status.connection?.last_success_at && <p className="st-muted">Last successful history check: {new Date(status.connection.last_success_at).toLocaleString()}</p>}
      {canEdit && <div className="st-table-tools">
        <label>Gateway protocol <select aria-label="Gateway protocol" value={protocol} disabled={busy || !status.available || status.connection?.enabled} onChange={event => setProtocol(event.target.value)}>{status.protocols.map(item => <option key={item.id} value={item.id}>{item.label} · {item.port}/{item.transport}</option>)}</select></label>
        <button className="st-button" disabled={busy || !status.available} onClick={() => void change(!status.connection?.enabled)}>{busy ? "Saving…" : status.connection?.enabled ? "Use native intake" : "Use Traccar gateway"}</button>
      </div>}
      {selected && !status.connection?.enabled && <p className="st-muted">For gateway intake, the installer must point this tracker to the tracking hostname on port {selected.port}. Selecting an intake source does not send commands to the device. Basic tracking stays on its current port until the tracker is reconfigured.</p>}
    </>}
  </section>;
}
