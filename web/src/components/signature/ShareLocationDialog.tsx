"use client";
import { useEffect, useState } from "react";
import { FiX } from "react-icons/fi";
import Modal from "./Modal";
import ConfirmDialog from "./ConfirmDialog";
import { geoRequest } from "./geo";
import styles from "./RecordDialogs.module.css";

type Share = { id: string; expiresAt: string; startsAt?: string | null; token?: string; shareType?: "LIVE" | "SNAPSHOT"; label?: string | null };
type Details = { showName: boolean; showPlate: boolean; showSpeed: boolean; showAddress: boolean };
const DETAIL_LABELS: [keyof Details, string][] = [["showName", "Vehicle name"], ["showPlate", "Number plate"], ["showSpeed", "Speed"], ["showAddress", "Street address"]];

export default function ShareLocationDialog({ deviceId, name, onClose }: { deviceId: string; name: string; onClose: () => void }) {
  const [shares, setShares] = useState<Share[]>([]);
  const [type, setType] = useState<"LIVE" | "SNAPSHOT">("LIVE");
  const [preset, setPreset] = useState("8"), [custom, setCustom] = useState("");
  const [startLater, setStartLater] = useState(false), [startsAt, setStartsAt] = useState("");
  const [label, setLabel] = useState("");
  const [details, setDetails] = useState<Details>({ showName: true, showPlate: true, showSpeed: true, showAddress: true });
  const [link, setLink] = useState(""), [busy, setBusy] = useState(false), [error, setError] = useState(""), [revision, setRevision] = useState(0), [revoke, setRevoke] = useState<Share | null>(null), [copied, setCopied] = useState(false);
  useEffect(() => { const controller = new AbortController(); void fetch(`/api/location-shares/vehicle/${encodeURIComponent(deviceId)}`, { signal: controller.signal }).then(async (response) => { if (!response.ok) throw new Error("Links could not be loaded."); setShares(await response.json()); }).catch((failure) => { if (!controller.signal.aborted) setError(failure.message); }); return () => controller.abort(); }, [deviceId, revision]);

  async function generate(event: React.FormEvent) {
    event.preventDefault(); if (busy) return;
    const start = type === "LIVE" && startLater ? new Date(startsAt) : null;
    if (start && (!Number.isFinite(start.getTime()) || start.getTime() <= Date.now())) { setError("Choose a future start time."); return; }
    const base = start ? start.getTime() : Date.now();
    const expiresAt = preset === "custom" ? new Date(custom) : new Date(base + Number(preset) * 3600000);
    if (!Number.isFinite(expiresAt.getTime()) || expiresAt.getTime() <= base) { setError("The link must expire after it starts."); return; }
    setBusy(true); setError("");
    try {
      const share = await geoRequest("/api/location-shares", "POST", { deviceId, expiresAt: expiresAt.toISOString(), startsAt: start?.toISOString(), shareType: type, label: label.trim() || undefined, ...details });
      setLink(`${window.location.origin}/share/${share.token}`); setCopied(false); setRevision((value) => value + 1);
    } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function remove() { if (!revoke || busy) return; setBusy(true); setError(""); try { await geoRequest(`/api/location-shares/${revoke.id}`, "DELETE"); setRevoke(null); setLink(""); setRevision((value) => value + 1); } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); } }
  const message = `${label.trim() || name}: ${type === "LIVE" ? "follow the live location" : "vehicle location"} here ${link}`;

  return <><Modal title="Share location" size="md" busy={busy} onClose={onClose} className={styles.dialog}>
    <header className={styles.head}><div className={styles.titles}><h2>Share location</h2><p>{name}</p></div><button className="st-icon-button" aria-label="Close sharing" disabled={busy} onClick={onClose}><FiX /></button></header>
    <form className={styles.form} onSubmit={generate}><div className="st-dialog-body">
      <p className={styles.hint}>Anyone with the link can see this vehicle on a map, without signing in, until the link expires or you revoke it. Links last up to 30 days.</p>
      {error && !revoke && <p className="st-error" role="alert">{error}</p>}
      <fieldset className="st-field" style={{ border: 0, padding: 0, margin: 0 }}><legend>Link type</legend>
        <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
          <label className="st-button" style={{ flex: 1, gap: 6 }}><input type="radio" name="share-type" checked={type === "LIVE"} onChange={() => setType("LIVE")} /> Live: follows the vehicle</label>
          <label className="st-button" style={{ flex: 1, gap: 6 }}><input type="radio" name="share-type" checked={type === "SNAPSHOT"} onChange={() => { setType("SNAPSHOT"); setStartLater(false); }} /> Snapshot: current position only</label>
        </div>
      </fieldset>
      <label className="st-field">Recipient or purpose (optional)<input className="st-input" maxLength={80} value={label} placeholder="e.g. Delivery to Acme Ltd" onChange={(event) => setLabel(event.target.value)} /></label>
      {type === "LIVE" && <label style={{ display: "flex", gap: 8, alignItems: "center" }}><input type="checkbox" checked={startLater} onChange={(event) => setStartLater(event.target.checked)} /> Start sharing later</label>}
      {type === "LIVE" && startLater && <label className="st-field">Starts at<input className="st-input" type="datetime-local" required value={startsAt} onChange={(event) => setStartsAt(event.target.value)} /></label>}
      <label className="st-field">Expires after{startLater ? " the start" : ""}<select className="st-input" value={preset} onChange={(event) => setPreset(event.target.value)}><option value="1">1 hour</option><option value="4">4 hours</option><option value="8">8 hours</option><option value="24">24 hours</option><option value="72">3 days</option><option value="168">7 days</option><option value="custom">Custom date and time</option></select></label>
      {preset === "custom" && <label className="st-field">Expiry date and time<input className="st-input" type="datetime-local" required value={custom} onChange={(event) => setCustom(event.target.value)} /></label>}
      <fieldset className="st-field" style={{ border: 0, padding: 0, margin: 0 }}><legend>Show the recipient</legend>
        <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(140px,1fr))", gap: 6 }}>
          {DETAIL_LABELS.map(([key, text]) => <label key={key} style={{ display: "flex", gap: 8, alignItems: "center" }}><input type="checkbox" checked={details[key]} onChange={(event) => setDetails((current) => ({ ...current, [key]: event.target.checked }))} /> {text}</label>)}
        </div>
      </fieldset>
      {link && <div className={styles.section} style={{ flexWrap: "wrap" }}>
        <label className="st-field" style={{ flex: "1 1 100%" }}>Link<input className="st-input" readOnly value={link} onFocus={(event) => event.target.select()} /></label>
        <button className="st-button" type="button" onClick={() => { void navigator.clipboard.writeText(link).then(() => setCopied(true)).catch(() => setError("Copy the link from the field above.")); }}>{copied ? "Copied" : "Copy link"}</button>
        <a className="st-button" href={`https://wa.me/?text=${encodeURIComponent(message)}`} target="_blank" rel="noopener noreferrer">WhatsApp</a>
        <a className="st-button" href={`mailto:?subject=${encodeURIComponent(`Location: ${label.trim() || name}`)}&body=${encodeURIComponent(message)}`}>Email</a>
      </div>}
      <h3>Active links</h3>{shares.length ? shares.map((share) => <div className={styles.section} key={share.id}><span><b>{share.shareType === "SNAPSHOT" ? "Snapshot" : "Live"}</b>{share.label ? ` · ${share.label}` : ""}<small className="st-muted" style={{ display: "block" }}>{share.startsAt && new Date(share.startsAt) > new Date() ? `Starts ${new Date(share.startsAt).toLocaleString()} · ` : ""}Expires {new Date(share.expiresAt).toLocaleString()}</small></span><button className="st-button st-small" type="button" onClick={() => setRevoke(share)}>Revoke</button></div>) : <p className={styles.hint}>No active links.</p>}
    </div><footer className={styles.foot}><button className="st-button" type="button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" disabled={busy}>{busy ? "Creating…" : "Create link"}</button></footer></form>
  </Modal><ConfirmDialog open={!!revoke} title="Revoke link" message="Anyone with this link will lose access immediately." confirmLabel="Revoke link" busy={busy} error={error} onConfirm={() => void remove()} onClose={() => { if (!busy) setRevoke(null); }} /></>;
}
