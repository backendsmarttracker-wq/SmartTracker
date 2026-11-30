"use client";
import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { FiCopy, FiLock, FiRefreshCw, FiSend, FiUnlock, FiX } from "react-icons/fi";
import Modal from "./Modal";
import styles from "./CommandsDialog.module.css";

type Preset = { id: string; label: string; command: string; interval: boolean };
type Sent = {
  id: string; label: string; command: string; transport: string; status: string;
  reply?: string | null; createdAt: string; repliedAt?: string | null; sentBy?: string | null;
};
type Overview = { online: boolean; protocol: string | null; presets: Preset[]; history: Sent[] };

const STATUS: Record<string, { label: string; tone: string }> = {
  SENT: { label: "Awaiting reply", tone: "warn" },
  REPLIED: { label: "Replied", tone: "good" },
  NO_REPLY: { label: "No reply yet", tone: "neutral" },
  FAILED: { label: "Failed", tone: "bad" },
  ACCEPTED: { label: "Accepted by gateway; device reply not confirmed", tone: "warn" },
  UNCONFIRMED: { label: "Submission unconfirmed — check before retrying", tone: "warn" },
};
const GT06_CHIPS = ["STATUS#", "PARAM#", "WHERE#", "SERVER#", "VERSION#", "TIMER,10,300#", "GMT#"];
const HOST = "gps.smarttracker.cloud";
const IP = "187.7.18.95";
const SMS_SAMPLES: { group: string; items: { label: string; text: string }[] }[] = [
  {
    group: "GT06 / Concox (port 5023)",
    items: [
      { label: "Point to Smart Tracker", text: `SERVER,1,${HOST},5023,0#` },
      { label: "If the unit refuses a hostname", text: `SERVER,0,${IP},5023,0#` },
      { label: "Clock on UTC", text: "GMT,E,0,0#" },
      { label: "APN · MTN Nigeria", text: "APN,web.gprs.mtnnigeria.net,web,web#" },
      { label: "APN · Airtel Nigeria", text: "APN,internet.ng.airtel.com,internet,internet#" },
      { label: "Check the server setting", text: "SERVER#" },
    ],
  },
  {
    group: "Teltonika FMB (port 5027; 5127 only after Fuel Hub prepares the tracking gateway). Start the SMS with two spaces",
    items: [
      { label: "Point to Smart Tracker", text: `  setparam 2004:${HOST};2005:5027;2006:0` },
      { label: "Fuel tracker after gateway is prepared", text: `  setparam 2004:${HOST};2005:5127;2006:0` },
      { label: "APN · MTN Nigeria", text: "  setparam 2001:web.gprs.mtnnigeria.net;2002:web;2003:web" },
      { label: "Check the server setting", text: "  getparam 2004" },
    ],
  },
  {
    group: "JT/T 808 trackers (port 5015) and JT/T 1078 video recorders (port 5019)",
    items: [
      { label: "JT/T 808 tracker: server and port", text: `${HOST}  ·  5015` },
      { label: "Video recorder: server and port", text: `${HOST}  ·  5019` },
    ],
  },
];

function badge(status: string) {
  const known = STATUS[status] ?? { label: status, tone: "neutral" };
  return <span className="st-status-badge" data-tone={known.tone}><i aria-hidden="true" />{known.label}</span>;
}

function when(value?: string | null) {
  return value ? new Date(value).toLocaleString([], { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", second: "2-digit" }) : "";
}

/** Send GPRS commands to a tracker, see its replies and history, and copy SMS setup commands. */
export default function CommandsDialog({ deviceId, deviceName, canControlEngine, onClose }: {
  deviceId: string;
  deviceName: string;
  canControlEngine: boolean;
  onClose: () => void;
}) {
  const [tab, setTab] = useState<"send" | "history" | "sms">("send");
  const [data, setData] = useState<Overview | null>(null);
  const [loadError, setLoadError] = useState("");
  const [presetId, setPresetId] = useState("location");
  const [custom, setCustom] = useState("");
  const [interval, setIntervalSeconds] = useState(30);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [current, setCurrent] = useState<Sent | null>(null);
  const [engine, setEngine] = useState<"immobilise" | "mobilise" | null>(null);
  const [password, setPassword] = useState("");
  const [notice, setNotice] = useState("");
  const [copied, setCopied] = useState("");
  const pollUntil = useRef(0);

  const load = useCallback(async () => {
    const response = await fetch(`/api/devices/${encodeURIComponent(deviceId)}/commands`, { cache: "no-store" }).catch(() => null);
    if (!response?.ok) {
      const body = response ? await response.json().catch(() => null) as { message?: string } | null : null;
      setLoadError(body?.message ?? "Commands could not be loaded.");
      return null;
    }
    const overview = (await response.json()) as Overview;
    setData(overview);
    setLoadError("");
    return overview;
  }, [deviceId]);

  useEffect(() => {
    const first = window.setTimeout(() => { void load(); }, 0);
    return () => window.clearTimeout(first);
  }, [load]);

  // While a command awaits its reply, refresh every 4 s for up to 2 minutes.
  useEffect(() => {
    if (!current || current.status !== "SENT") return;
    const timer = window.setInterval(async () => {
      const overview = await load();
      const latest = overview?.history.find((row) => row.id === current.id);
      if (latest) setCurrent(latest);
      if (!latest || latest.status !== "SENT" || Date.now() > pollUntil.current) window.clearInterval(timer);
    }, 4000);
    return () => window.clearInterval(timer);
  }, [current, load]);

  const preset = data?.presets.find((item) => item.id === presetId);

  async function send(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const body = presetId === "custom"
        ? { text: custom.trim() }
        : { preset: presetId, ...(preset?.interval ? { intervalSeconds: interval } : {}) };
      const response = await fetch(`/api/devices/${encodeURIComponent(deviceId)}/commands`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(body),
      });
      const result = await response.json().catch(() => null) as (Sent & { message?: string }) | null;
      if (!response.ok || !result?.id) {
        setError(result?.message ?? "The command could not be sent.");
        return;
      }
      pollUntil.current = Date.now() + 2 * 60 * 1000;
      setCurrent(result);
      void load();
    } catch {
      setError("The command could not be sent. Check your connection.");
    } finally {
      setBusy(false);
    }
  }

  async function sendEngine(event: FormEvent) {
    event.preventDefault();
    if (!engine || busy) return;
    if (!password) { setError("Enter your password to continue."); return; }
    setBusy(true);
    setError("");
    try {
      const reauth = await fetch("/api/auth/reauth", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ password, deviceId, action: engine.toUpperCase() }),
      });
      const confirmation = await reauth.json().catch(() => null) as { token?: string; message?: string } | null;
      if (!reauth.ok || !confirmation?.token) {
        setError(confirmation?.message ?? "Your password could not be confirmed.");
        return;
      }
      const response = await fetch(`/api/devices/${encodeURIComponent(deviceId)}/control`, {
        method: "POST",
        headers: { "content-type": "application/json", "Idempotency-Key": crypto.randomUUID(), "X-Reauth-Token": confirmation.token },
        body: JSON.stringify({ action: engine }),
      });
      const result = await response.json().catch(() => null) as { message?: string } | null;
      if (!response.ok) {
        setError(result?.message ?? "The engine command could not be sent.");
        return;
      }
      setNotice(result?.message ?? "Engine command sent.");
      setEngine(null);
      setPassword("");
      pollUntil.current = Date.now() + 2 * 60 * 1000;
      const overview = await load();
      const latest = overview?.history[0];
      if (latest) setCurrent(latest);
    } catch {
      setError("The engine command could not be sent. Check your connection.");
    } finally {
      setBusy(false);
    }
  }

  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(text);
      window.setTimeout(() => setCopied((value) => (value === text ? "" : value)), 1500);
    } catch {
      setCopied("");
    }
  }

  return (
    <Modal title={`Commands for ${deviceName}`} size="md" busy={busy} onClose={onClose} className={styles.dialog}>
      <header>
        <div className={styles.titles}>
          <h2>Commands</h2>
          <p>{deviceName}</p>
        </div>
        <button className="st-icon-button" aria-label="Close commands" onClick={onClose} disabled={busy}><FiX /></button>
      </header>
      <div className={styles.tabs} role="tablist" aria-label="Commands">
        {(["send", "history", "sms"] as const).map((id) => (
          <button key={id} type="button" role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>
            {id === "send" ? "Send" : id === "history" ? `History${data?.history.length ? ` (${data.history.length})` : ""}` : "SMS setup"}
          </button>
        ))}
      </div>
      <div className="st-dialog-body">
        {loadError && <p className="st-error" role="alert">{loadError}</p>}
        {tab === "send" && (
          <>
            <p className={styles.connection} data-online={data?.online ? "true" : "false"}>
              <i aria-hidden="true" />
              {data == null ? "Checking connection…" : data.online
                ? `Connected over GPRS${data.protocol ? ` (${data.protocol === "TELTONIKA" ? "Teltonika" : "GT06"})` : ""}. Commands are delivered straight away.`
                : "Not connected right now. Commands go over the tracker's data connection; use SMS setup if it never connects."}
            </p>
            <form className={styles.form} onSubmit={send}>
              <label className="st-field">
                <span>Quick command</span>
                <select className="st-input" value={presetId} onChange={(event) => setPresetId(event.target.value)} disabled={busy}>
                  {(data?.presets ?? []).map((item) => <option key={item.id} value={item.id}>{item.label}</option>)}
                  <option value="custom">Custom command…</option>
                </select>
              </label>
              {preset?.interval && (
                <label className="st-field">
                  <span>Report interval (seconds)</span>
                  <input className="st-input" type="number" min={10} max={3600} value={interval} onChange={(event) => setIntervalSeconds(Number(event.target.value))} disabled={busy} />
                </label>
              )}
              {presetId === "custom" ? (
                <>
                  <label className="st-field">
                    <span>Command text</span>
                    <input className="st-input" value={custom} maxLength={160} placeholder="e.g. STATUS#" onChange={(event) => setCustom(event.target.value)} disabled={busy} required />
                  </label>
                  {data?.protocol !== "TELTONIKA" && (
                    <div className={styles.chips} aria-label="Common GT06 commands">
                      {GT06_CHIPS.map((chip) => <button key={chip} type="button" onClick={() => setCustom(chip)}>{chip}</button>)}
                    </div>
                  )}
                </>
              ) : preset ? (
                <p className={styles.preview}>Sends <code>{preset.interval ? preset.command.replace("{seconds}", String(interval)) : preset.command}</code></p>
              ) : null}
              <footer className={styles.footer}>
                <button className="st-button st-primary" disabled={busy || !data?.online}><FiSend aria-hidden="true" />{busy ? "Sending…" : "Send"}</button>
              </footer>
            </form>
            {current && (
              <section className={styles.result} aria-live="polite">
                <div className={styles.resultHead}><strong>{current.label}</strong>{badge(current.status)}</div>
                <code>{current.command}</code>
                {current.status === "SENT" && <p className={styles.muted}><FiRefreshCw className={styles.spin} aria-hidden="true" /> Waiting for the device to reply…</p>}
                {current.reply && <pre>{current.reply}</pre>}
                {current.status === "NO_REPLY" && <p className={styles.muted}>No reply within 2 minutes. Some commands apply without replying.</p>}
              </section>
            )}
            {canControlEngine && (
              <section className={styles.engine}>
                <h3><FiLock aria-hidden="true" />Engine</h3>
                <p>Only sent while the vehicle is stopped with the ignition off. You confirm with your password.</p>
                {engine ? (
                  <form className={styles.form} onSubmit={sendEngine}>
                    <label className="st-field">
                      <span>Your password to {engine === "immobilise" ? "cut the engine" : "restore the engine"}</span>
                      <input className="st-input" type="password" autoComplete="current-password" value={password} onChange={(event) => setPassword(event.target.value)} disabled={busy} autoFocus />
                    </label>
                    <footer className={styles.footer}>
                      <button type="button" className="st-button" onClick={() => { setEngine(null); setPassword(""); }} disabled={busy}>Cancel</button>
                      <button className={`st-button ${engine === "immobilise" ? "st-danger" : "st-primary"}`} disabled={busy}>
                        {busy ? "Sending…" : engine === "immobilise" ? "Cut engine" : "Restore engine"}
                      </button>
                    </footer>
                  </form>
                ) : (
                  <div className={styles.engineButtons}>
                    <button type="button" className="st-button st-danger" onClick={() => { setError(""); setEngine("immobilise"); }}><FiLock aria-hidden="true" />Immobilise</button>
                    <button type="button" className="st-button" onClick={() => { setError(""); setEngine("mobilise"); }}><FiUnlock aria-hidden="true" />Restore engine</button>
                  </div>
                )}
              </section>
            )}
            {error && <p className="st-error" role="alert">{error}</p>}
            {notice && <p role="status" className={styles.notice}>{notice}</p>}
          </>
        )}
        {tab === "history" && (
          data?.history.length ? (
            <ul className={styles.history}>
              {data.history.map((row) => (
                <li key={row.id}>
                  <div className={styles.resultHead}><strong>{row.label}</strong>{badge(row.status)}</div>
                  <code>{row.command}</code>
                  {row.reply && <pre>{row.reply}</pre>}
                  <small>{when(row.createdAt)}{row.sentBy ? ` · ${row.sentBy}` : ""} · {row.transport}</small>
                </li>
              ))}
            </ul>
          ) : <p className={styles.muted}>No commands sent to this tracker yet.</p>
        )}
        {tab === "sms" && (
          <div className={styles.sms}>
            <p className={styles.muted}>Send these by SMS to the tracker&apos;s SIM number when it is not connected, for example to point it at Smart Tracker. One command per SMS; wait for each reply.</p>
            {SMS_SAMPLES.map((group) => (
              <section key={group.group}>
                <h3>{group.group}</h3>
                {group.items.map((item) => (
                  <div key={item.text} className={styles.smsRow}>
                    <span><small>{item.label}</small><code>{item.text}</code></span>
                    <button type="button" className="st-icon-button" aria-label={`Copy ${item.label}`} onClick={() => void copy(item.text)}>
                      {copied === item.text ? "✓" : <FiCopy />}
                    </button>
                  </div>
                ))}
              </section>
            ))}
          </div>
        )}
      </div>
    </Modal>
  );
}
