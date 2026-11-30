"use client";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import { FiLink, FiRepeat, FiX } from "react-icons/fi";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import { geoRequest } from "./geo";
import { type DataRow } from "./data";
import { clearScopedReads } from "@/lib/scopedReadCache";
import styles from "./RegistrationForms.module.css";

type Link = { organisationId: string; name: string; status: string };
type Overview = { deviceId: string; ownerId: string | null; ownerName: string | null; plan: string | null; planName: string | null; secondary: Link[] };
type Mode = "SECONDARY" | "PRIMARY";

const MODES: { id: Mode; title: string; hint: string; icon: typeof FiLink }[] = [
  { id: "SECONDARY", title: "Secondary: share visibility", icon: FiLink,
    hint: "The account sees the vehicle on its map, history, alerts and reports. Ownership and the licence seat stay with the current owner." },
  { id: "PRIMARY", title: "Primary: transfer ownership", icon: FiRepeat,
    hint: "The account becomes the owner. The current seat is released and a free seat of the same plan in that account is used." },
];

/** Owner, plan and secondary accounts of one vehicle; link another account as secondary or move ownership (primary). */
export default function AccountLinksDialog({ row, onClose, onSaved }: { row: DataRow; onClose: () => void; onSaved: () => void }) {
  const id = String(row.id), name = String(row.vehiclePlate || row.name || "Vehicle");
  const [data, setData] = useState<Overview | null>(null), [loadError, setLoadError] = useState("");
  const [account, setAccount] = useState(""), [mode, setMode] = useState<Mode>("SECONDARY");
  const [busy, setBusy] = useState(false), [error, setError] = useState(""), [notice, setNotice] = useState("");
  const load = useCallback(async () => {
    try { const response = await fetch(`/api/devices/${encodeURIComponent(id)}/account-links`, { cache: "no-store" }); const body = await response.json().catch(() => null); if (!response.ok) throw Error(body?.message ?? "Account links are unavailable."); setData(body); setLoadError(""); }
    catch (cause) { setLoadError((cause as Error).message); }
  }, [id]);
  useEffect(() => { const timer = setTimeout(() => void load(), 0); return () => clearTimeout(timer); }, [load]);
  function changed(result: Overview, message: string) { setData(result); setNotice(message); setAccount(""); clearScopedReads(); onSaved(); }
  async function submit(event: FormEvent) {
    event.preventDefault(); if (busy) return;
    if (!account) { setError("Choose an account."); return; }
    setBusy(true); setError(""); setNotice("");
    try { const result = await geoRequest(`/api/devices/${encodeURIComponent(id)}/account-links`, "POST", { organisationId: account, mode }) as Overview; changed(result, mode === "PRIMARY" ? `${result.ownerName ?? "The account"} now owns ${name}.` : `${name} is now shared with the account.`); }
    catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  async function remove(link: Link) {
    if (busy) return; setBusy(true); setError(""); setNotice("");
    try { changed(await geoRequest(`/api/devices/${encodeURIComponent(id)}/account-links/${encodeURIComponent(link.organisationId)}`, "DELETE") as Overview, `${link.name} no longer sees ${name}.`); }
    catch (cause) { setError((cause as Error).message); } finally { setBusy(false); }
  }
  return <Modal title="Account links" busy={busy} onClose={onClose} className={styles.shell}><form onSubmit={submit}>
    <header><div><h2>Account links</h2><p>{name}</p></div><button type="button" className="st-icon-button" disabled={busy} aria-label="Close" onClick={onClose}><FiX /></button></header>
    <div className={styles.body}>
      {loadError && <p className="st-error" role="alert">{loadError}</p>}
      {!data && !loadError && <p role="status">Loading account links…</p>}
      {data && <section className={styles.section}>
        <dl className={styles.facts}>
          <div><dt>Owner (primary)</dt><dd>{data.ownerName ?? "—"}</dd></div>
          <div><dt>Licence</dt><dd>{data.planName ?? "No active seat"}</dd></div>
        </dl>
        <div className={styles.field}><span>Shared with (secondary)</span>
          {data.secondary.length ? <ul className={styles.linkList}>{data.secondary.map((link) => <li key={link.organisationId}><span>{link.name}{link.status && link.status.toLowerCase() !== "active" ? <small> · {link.status}</small> : null}</span><button type="button" className="st-button st-small" disabled={busy} onClick={() => void remove(link)}>Remove</button></li>)}</ul> : <small>Not shared with other accounts.</small>}
        </div>
      </section>}
      {data && <section className={styles.section}>
        <h3>Link another account</h3>
        <div className={styles.field}><span>Account *</span><AccountPicker endpoint="/api/accounts" label="Account to link" emptyLabel="Choose an account…" required value={account} disabled={busy} onChange={(value) => { setAccount(value); setError(""); }} /></div>
        <fieldset className={styles.choices} disabled={busy}><legend>Link type</legend>
          {MODES.map((option) => <label key={option.id} className={styles.choice} data-active={mode === option.id || undefined}>
            <input type="radio" name="link-mode" value={option.id} checked={mode === option.id} onChange={() => setMode(option.id)} />
            <option.icon aria-hidden="true" /><span><strong>{option.title}</strong><small>{option.hint}</small></span>
          </label>)}
        </fieldset>
        {error && <p className="st-error" role="alert">{error}</p>}
        {notice && <p className={styles.callout} role="status">{notice}</p>}
      </section>}
    </div>
    <footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Close</button><button className="st-button st-primary" disabled={busy || !data || !account}>{busy ? "Saving…" : mode === "PRIMARY" ? "Transfer ownership" : "Share vehicle"}</button></footer>
  </form></Modal>;
}
