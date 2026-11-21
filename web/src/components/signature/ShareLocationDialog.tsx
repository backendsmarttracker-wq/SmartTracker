"use client";
import { useEffect, useState } from "react";
import { FiX } from "react-icons/fi";
import Modal from "./Modal";
import ConfirmDialog from "./ConfirmDialog";
import { geoRequest } from "./geo";
import styles from "./RecordDialogs.module.css";
type Share = { id: string; expiresAt: string; token?: string };
export default function ShareLocationDialog({ deviceId, name, onClose }: { deviceId: string; name: string; onClose: () => void }) {
  const [shares, setShares] = useState<Share[]>([]), [preset, setPreset] = useState("8"), [custom, setCustom] = useState("");
  const [link, setLink] = useState(""), [busy, setBusy] = useState(false), [error, setError] = useState(""), [revision, setRevision] = useState(0), [revoke, setRevoke] = useState<Share | null>(null), [copied, setCopied] = useState(false);
  useEffect(() => { const controller = new AbortController(); void fetch(`/api/location-shares/vehicle/${encodeURIComponent(deviceId)}`, { signal: controller.signal }).then(async (response) => { if (!response.ok) throw new Error("Links could not be loaded."); setShares(await response.json()); }).catch((failure) => { if (!controller.signal.aborted) setError(failure.message); }); return () => controller.abort(); }, [deviceId, revision]);
  async function generate(event: React.FormEvent) {
    event.preventDefault(); if (busy) return;
    const expiresAt = preset === "custom" ? new Date(custom) : new Date(Date.now() + Number(preset) * 3600000);
    if (!Number.isFinite(expiresAt.getTime()) || expiresAt.getTime() <= Date.now()) { setError("Choose a future expiry time."); return; }
    setBusy(true); setError("");
    try { const share = await geoRequest("/api/location-shares", "POST", { deviceId, expiresAt: expiresAt.toISOString() }); setLink(`${window.location.origin}/share/${share.token}`); setCopied(false); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function remove() { if (!revoke || busy) return; setBusy(true); setError(""); try { await geoRequest(`/api/location-shares/${revoke.id}`, "DELETE"); setRevoke(null); setLink(""); setRevision((value) => value + 1); } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); } }
  return <><Modal title="Share live location" size="md" busy={busy} onClose={onClose} className={styles.dialog}>
    <header className={styles.head}><div className={styles.titles}><h2>Share live location</h2><p>{name}</p></div><button className="st-icon-button" aria-label="Close sharing" disabled={busy} onClick={onClose}><FiX /></button></header>
    <form className={styles.form} onSubmit={generate}><div className="st-dialog-body">
      <p className={styles.hint}>Anyone with the link can view this vehicle’s position until it expires or you revoke it. A link can last up to 30 days.</p>
      {error && !revoke && <p className="st-error" role="alert">{error}</p>}
      <label className="st-field">Expires after<select className="st-input" value={preset} onChange={(event) => setPreset(event.target.value)}><option value="1">1 hour</option><option value="8">8 hours</option><option value="24">24 hours</option><option value="custom">Custom</option></select></label>
      {preset === "custom" && <label className="st-field">Expiry date and time<input className="st-input" type="datetime-local" required value={custom} onChange={(event) => setCustom(event.target.value)} /></label>}
      {link && <div className={styles.section}><label className="st-field">Public link<input className="st-input" readOnly value={link} onFocus={(event) => event.target.select()} /></label><button className="st-button" type="button" onClick={() => { void navigator.clipboard.writeText(link).then(() => setCopied(true)).catch(() => setError("Copy the link from the field above.")); }}>{copied ? "Copied" : "Copy link"}</button></div>}
      <h3>Active links</h3>{shares.length ? shares.map((share) => <div className={styles.section} key={share.id}><span>Expires {new Date(share.expiresAt).toLocaleString()}</span><button className="st-button st-small" type="button" onClick={() => setRevoke(share)}>Revoke</button></div>) : <p className={styles.hint}>No active links.</p>}
    </div><footer className={styles.foot}><button className="st-button" type="button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" disabled={busy}>{busy ? "Creating…" : "Create link"}</button></footer></form>
  </Modal><ConfirmDialog open={!!revoke} title="Revoke link" message="Anyone with this link will lose access immediately." confirmLabel="Revoke link" busy={busy} error={error} onConfirm={() => void remove()} onClose={() => { if (!busy) setRevoke(null); }} /></>;
}
