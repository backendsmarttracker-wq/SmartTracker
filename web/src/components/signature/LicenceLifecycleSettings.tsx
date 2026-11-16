"use client";

import { useEffect, useState } from "react";
import AccountPicker from "./AccountPicker";
import { clearScopedReads } from "@/lib/scopedReadCache";

type Policy = { organisationId: string; graceDays: number; autoRenew: boolean; leadDays: number; canChangeGrace: boolean; trialMode: string; approvalCurrent: boolean };
export default function LicenceLifecycleSettings({ apiPrefix, accountEndpoint, canManage }: { apiPrefix: string; accountEndpoint: string; canManage: (id: unknown) => boolean }) {
  const [account, setAccount] = useState("");
  const [policy, setPolicy] = useState<Policy | null>(null), [baseline, setBaseline] = useState("");
  const [busy, setBusy] = useState(false), [loadedKey, setLoadedKey] = useState(""), [error, setError] = useState(""), [notice, setNotice] = useState("");
  const [revision, setRevision] = useState(0);
  const requestKey = `${apiPrefix}:${account}:${revision}`;
  const loading = Boolean(account && loadedKey !== requestKey);
  useEffect(() => {
    if (!account) return;
    const controller = new AbortController();
    fetch(`${apiPrefix}/policy?organisationId=${encodeURIComponent(account)}`, { cache: "no-store", signal: controller.signal })
      .then(async response => { if (!response.ok) throw Error("Lifecycle settings could not be loaded."); return response.json() as Promise<Policy>; })
      .then(value => { if (!controller.signal.aborted) { setPolicy(value); setBaseline(JSON.stringify(value)); } })
      .catch(cause => { if (!controller.signal.aborted) setError(cause.message); })
      .finally(() => { if (!controller.signal.aborted) setLoadedKey(requestKey); });
    return () => controller.abort();
  }, [account, apiPrefix, requestKey]);
  return <section className="st-card" style={{ marginTop: 16 }} aria-labelledby="licence-lifecycle-title">
    <div className="st-card-head"><h2 id="licence-lifecycle-title">Account lifecycle</h2></div>
    <form className="st-card-body" onSubmit={async event => {
      event.preventDefault(); if (!policy || busy || !canManage(account)) return; setBusy(true); setError(""); setNotice("");
      try {
        const response = await fetch(`${apiPrefix}/policy`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ organisationId: account, graceDays: policy.graceDays, autoRenew: policy.autoRenew, leadDays: policy.leadDays }) });
        const value = await response.json().catch(() => null);
        if (!response.ok) throw Error(value?.message ?? "Lifecycle policy could not be saved.");
        setPolicy(value); setBaseline(JSON.stringify(value)); clearScopedReads(); setNotice("Lifecycle policy saved.");
      } catch (cause) { setError(cause instanceof Error ? cause.message : "Lifecycle policy could not be saved."); }
      finally { setBusy(false); }
    }}>
      <fieldset disabled={busy} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>
        <AccountPicker endpoint={accountEndpoint} label="Lifecycle account" emptyLabel="Choose an account" disabled={busy} value={account} onChange={id => { setAccount(id); setPolicy(null); setNotice(""); setError(""); }} />
        {loading && <p className="st-muted" role="status">Loading lifecycle settings…</p>}
        {policy && <>
          <div className="st-grid st-grid-3" style={{ marginTop: 16 }}>
            <label className="st-field"><span>Grace days</span><input className="st-input" type="number" min={0} max={30} required disabled={!policy.canChangeGrace || !canManage(account)} value={policy.graceDays} onChange={event => setPolicy({ ...policy, graceDays: Number(event.target.value) })} /><small className="st-muted">Root controls access after expiry. Default: 0 days.</small></label>
            <label className="st-field"><span>Renewal lead days</span><input className="st-input" type="number" min={0} max={60} required disabled={!policy.autoRenew || !canManage(account)} value={policy.leadDays} onChange={event => setPolicy({ ...policy, leadDays: Number(event.target.value) })} /><small className="st-muted">Capped at half the current term for short licences.</small></label>
            <label className="st-field"><span>Automatic renewal</span><span><input type="checkbox" checked={policy.autoRenew} disabled={!canManage(account)} onChange={event => setPolicy({ ...policy, autoRenew: event.target.checked })} /> Renew from existing stock</span><small className="st-muted">Uses a full seat of the same plan held by this account.</small></label>
          </div>
          <p className="st-muted">Trials use issued seats with a fixed end date. Renewal pauses when the approving administrator’s access changes.</p>
          {policy.autoRenew && !policy.approvalCurrent && <p role="status">Renewal approval has expired. {canManage(account) ? "Save this policy to approve renewal again." : "Ask an account administrator to approve renewal again."}</p>}
          <button className="st-button st-primary" type="submit" disabled={busy || !canManage(account) || (baseline === JSON.stringify(policy) && (!policy.autoRenew || policy.approvalCurrent))}>{busy ? "Saving…" : "Save lifecycle policy"}</button>
        </>}
      </fieldset>
      {error && <p className="st-error" role="alert">{error} {!policy && account && <button className="st-button st-small" type="button" onClick={() => setRevision(value => value + 1)}>Retry</button>}</p>}
      {notice && <p role="status">{notice}</p>}
    </form>
  </section>;
}
