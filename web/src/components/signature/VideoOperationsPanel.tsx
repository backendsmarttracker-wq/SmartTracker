"use client";
import { useEffect, useState } from "react";
import { FiRefreshCw, FiX } from "react-icons/fi";
import Modal from "./Modal";
import styles from "./VideoOperationsPanel.module.css";
import { videoApi, videoBytes, videoDate, videoError } from "./videoShared";
type Check = { check_key: string; state: string; detail: string; email_eligible: boolean; consecutive_failures: number; first_failed_at: string | null; notice_queued_at: string | null; checked_at: string };
type Operations = { checks: Check[]; emailRecipientsConfigured: boolean; storage: { retained_bytes: number; pending_upload_bytes: number; held_bytes: number; pending_upload_files: number; processing_review_files: number; expired_files_pending_delete: number }; retention: { retention_class: string; files: number; bytes: number }[]; deliveries: { status: string; notices: number }[]; recoveryIssues: { media_id: string; device_id: string; reason: string; first_noticed_at: string }[] };
const RING = 2 * Math.PI * 52;
const nameOf = (check: Check) => check.check_key.replaceAll("_", " ");
const words = (value: string) => value.replaceAll("_", " ").toLowerCase();

function Stats({ items }: { items: [string, string][] }) {
  return <dl className={styles.stats}>{items.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>;
}

function CheckItem({ check }: { check: Check }) {
  const failing = check.state !== "HEALTHY";
  return <li data-failing={failing || undefined} title={`${check.detail} · checked ${videoDate(check.checked_at)}`}><i aria-hidden="true" /><div><strong>{nameOf(check)}</strong>
    {failing ? <>
      <small>{words(check.state)} · {words(check.detail)}</small>
      <small>{check.consecutive_failures} in a row{check.first_failed_at && ` since ${videoDate(check.first_failed_at)}`}</small>
      {check.notice_queued_at && <small>Incident notice queued</small>}
    </> : <small>Healthy</small>}
  </div></li>;
}

/** Video service health at a glance; every check and file count sits in the details dialog. */
export default function VideoOperationsPanel({ refresh = 0 }: { refresh?: number }) {
  const [result, setResult] = useState<{ data?: Operations; error?: string } | null>(null), [revision, setRevision] = useState(0), [open, setOpen] = useState(false);
  useEffect(() => { const controller = new AbortController(); void videoApi<Operations>("/api/video/operations", { signal: controller.signal }).then(data => setResult({ data })).catch(cause => { if (!controller.signal.aborted) setResult({ error: videoError(cause) }); }); return () => controller.abort(); }, [revision, refresh]);
  const data = result?.data, checks = data?.checks ?? [];
  const failing = checks.filter(check => check.state !== "HEALTHY"), healthy = checks.length - failing.length;
  const arc = checks.length ? healthy / checks.length * RING : 0;
  const retry = () => setRevision(value => value + 1);
  return <section className={`st-card st-card-body ${styles.card}`}>
    <div className={styles.head}><h2>Video health</h2>{data && <button type="button" className="st-button st-small" onClick={() => setOpen(true)}>Details</button>}</div>
    {result?.error ? <p className="st-error" role="alert">{result.error} <button type="button" className="st-button st-small" onClick={retry}>Retry</button></p> : !data ? <p className="text-xs text-[var(--st-muted)]" role="status">Loading video health…</p> : <>
      <div className={`st-donut ${styles.chart}`}>
        <div className="st-donut-chart">
          <svg viewBox="0 0 140 140" role="img" aria-label={`${healthy} of ${checks.length} video checks healthy`}>
            <circle cx="70" cy="70" r="52" fill="none" strokeWidth="20" stroke={failing.length ? "var(--st-red)" : "var(--st-line)"} />
            {healthy > 0 && <circle cx="70" cy="70" r="52" fill="none" strokeWidth="20" stroke="var(--st-green)" strokeDasharray={`${arc} ${RING - arc}`} transform="rotate(-90 70 70)" />}
          </svg>
          <span><strong>{checks.length ? `${healthy}/${checks.length}` : "—"}</strong><small>healthy</small></span>
        </div>
        <div className="st-chart-legend">
          <div><i style={{ background: "var(--st-green)" }} /><span>Healthy</span><strong>{healthy}</strong></div>
          <div><i style={{ background: "var(--st-red)" }} /><span>Failing</span><strong>{failing.length}</strong></div>
        </div>
      </div>
      {failing.length > 0 && <p className={styles.notice} role="status">Failing: {failing.slice(0, 3).map(nameOf).join(", ")}{failing.length > 3 && ` and ${failing.length - 3} more`}</p>}
      {!data.emailRecipientsConfigured && <p className={styles.notice}>No email recipients set for failures.</p>}
      <Stats items={[["Stored", videoBytes(data.storage.retained_bytes)], ["To upload", String(data.storage.pending_upload_files)], ["To review", String(data.storage.processing_review_files + data.recoveryIssues.length)]]} />
    </>}
    {open && data && <Modal title="Video health" onClose={() => setOpen(false)}>
      <header className={styles.modalHead}><h2>Video health</h2><div><button type="button" className="st-icon-button" aria-label="Refresh video health" onClick={retry}><FiRefreshCw /></button><button type="button" className="st-icon-button" aria-label="Close" onClick={() => setOpen(false)}><FiX /></button></div></header>
      <div className={styles.modalBody}>
        {checks.length ? <>
          <ul className={styles.checks}>{[...failing, ...checks.filter(check => check.state === "HEALTHY")].map(check => <CheckItem key={check.check_key} check={check} />)}</ul>
          <p className={styles.muted}>Last checked {videoDate(checks.reduce((latest, check) => check.checked_at > latest ? check.checked_at : latest, checks[0].checked_at))}</p>
        </> : <p className={styles.muted}>No completed checks yet. Monitoring begins after video storage or recorder services are configured.</p>}
        <Stats items={[
          ["Stored", videoBytes(data.storage.retained_bytes)],
          ["Held", videoBytes(data.storage.held_bytes)],
          ["To upload", `${data.storage.pending_upload_files} files · ${videoBytes(data.storage.pending_upload_bytes)}`],
          ["Processing to review", String(data.storage.processing_review_files)],
          ["Expired, to delete", String(data.storage.expired_files_pending_delete)],
          ...data.retention.map((group): [string, string] => [`Kept: ${words(group.retention_class)}`, `${group.files} files · ${videoBytes(group.bytes)}`]),
        ]} />
        {data.recoveryIssues.length > 0 && <details className="rounded-lg border border-[color-mix(in_srgb,var(--st-amber)_35%,transparent)] p-3 text-xs"><summary className="font-semibold text-[var(--st-amber)]">Files needing recovery review ({data.recoveryIssues.length} shown)</summary><ul className="mt-3 space-y-2">{data.recoveryIssues.map(issue => <li key={issue.media_id}><strong>{issue.reason}</strong><span className="mt-1 block break-all text-[var(--st-muted)]">Media {issue.media_id} · Camera {issue.device_id} · First noticed {videoDate(issue.first_noticed_at)}</span></li>)}</ul></details>}
        <p className={styles.muted}>{data.emailRecipientsConfigured ? "An email is sent after two failures in a row of the same check." : "No operations email recipients are set, so failures show only here."}</p>
      </div>
    </Modal>}
  </section>;
}
