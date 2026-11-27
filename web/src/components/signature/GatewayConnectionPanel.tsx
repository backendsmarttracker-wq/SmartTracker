"use client";
import { useEffect, useState } from "react";
import { geoRequest } from "./geo";
export type GatewayStatus = { available: boolean; protocol?: string; protocols: { id: string; label: string; port: number; transport: string }[]; connection: { enabled: boolean; activated_at: string | null; pending_native: boolean; last_success_at: string | null; last_error: string | null } | null };
export default function GatewayConnectionPanel({ deviceId, canEdit, onSaved }: { deviceId: string; canEdit: boolean; onSaved?: () => void }) {
  const [status, setStatus] = useState<GatewayStatus | null>(null), [protocol, setProtocol] = useState("teltonika");
  const [busy, setBusy] = useState(false), [error, setError] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    fetch(`/api/devices/${encodeURIComponent(deviceId)}/gateway`, { signal: controller.signal, cache: "no-store" })
      .then(async response => { const body = await response.json(); if (!response.ok) throw Error(body.message ?? "Tracking intake is unavailable"); return body; })
      .then(body => { if (!controller.signal.aborted) { setStatus(body); if(body.protocol)setProtocol(body.protocol); } }).catch(cause => { if (!controller.signal.aborted) setError(cause.message); });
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
      <p><strong>{status.connection?.activated_at ? status.connection.pending_native ? "Gateway active · waiting for native tracker connection" : "Traccar gateway active" : status.connection?.enabled ? "Gateway prepared · native intake remains active" : "Native intake active"}</strong></p>
      {!status.available && <p className="st-muted">General gateway ingestion needs operator activation before a tracker can be connected.</p>}
      {status.connection?.last_error && <p role="alert" className="st-error">History recovery needs attention. The intake worker reported {status.connection.last_error}.</p>}
      {status.connection?.last_success_at && <p className="st-muted">Last successful history check: {new Date(status.connection.last_success_at).toLocaleString()}</p>}
      {canEdit && <div className="st-table-tools">
        <label>Gateway protocol <select aria-label="Gateway protocol" value={protocol} disabled={busy || !status.available || status.connection?.enabled} onChange={event => setProtocol(event.target.value)}>{status.protocols.map(item => <option key={item.id} value={item.id}>{item.label} · {item.port}/{item.transport}</option>)}</select></label>
        <button className="st-button" disabled={busy || !status.available} onClick={() => void change(status.connection?.pending_native ? true : !status.connection?.enabled)}>{busy ? "Saving…" : status.connection?.pending_native ? "Keep gateway intake" : status.connection?.activated_at ? "Prepare native intake" : status.connection?.enabled ? "Cancel gateway preparation" : "Prepare Traccar gateway"}</button>
      </div>}
      {selected && !status.connection?.activated_at && <p className="st-muted">After preparing the gateway, point this tracker to the tracking hostname on port {selected.port}. Native tracking continues until a valid gateway transmission verifies the switch. Buffered fixes retain their original capture times and cannot trigger current alerts. Preparation does not send commands to the device.</p>}
      {status.connection?.pending_native && <p className="st-muted">Point the tracker back to its native listener. Gateway tracking continues until a valid native position verifies the switch. Only the authoritative intake enters tracking history.</p>}
    </>}
  </section>;
}
