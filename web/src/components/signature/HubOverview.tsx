"use client";
import { alertLabel } from "@/lib/alertLabel";
import Link from "next/link";
import { useEffect, useState } from "react";
import PageHeader from "./PageHeader";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import SummaryCards from "./SummaryCards";
import { accentFor, accentIcon, type Accent } from "./accent";

type Item = { id: string; title: string; status: string; href: string };
type Overview = { metrics: { label: string; value: number }[]; recentTitle: string; recent: Item[]; attentionTitle: string; attention: Item[]; date: string };
const targets = { control: { href: "/app/devices-mgmt", label: "View devices" }, video: { href: "/app/cctv", label: "View streams" }, maintenance: { href: "/app/maintenance", label: "View work orders" } };
const metricLabels = { control: ["Registered devices", "Vehicle labels missing", "Awaiting activation"], video: ["Registered cameras", "Vehicle linked", "Standalone cameras"], maintenance: ["Service records", "Open work orders", "Overdue"] };
export default function HubOverview({ id }: { id: string }) {
  const { account, scope } = useWorkspace();
  return <OverviewPanel key={JSON.stringify([id, account.id, account.roles, account.moduleAccess, scope])} id={id} />;
}
function OverviewPanel({ id }: { id: string }) {
  const page = pageById(id)!, { scope } = useWorkspace();
  const hub = page.hub as keyof typeof targets, target = targets[hub];
  const [result, setResult] = useState<{ data?: Overview; error?: string } | null>(null), [revision, setRevision] = useState(0);
  useEffect(() => {
    if (scope?.length === 0 || !target) return;
    const controller = new AbortController(), query = new URLSearchParams();scope?.forEach((value) => query.append("organisationId", value));
    fetch(`/api/workspaces/${hub}/overview?${query}`, { signal: controller.signal, cache: "no-store" }).then(async (response) => { const data = await response.json(); if (!response.ok) throw Error(data?.message ?? "Overview could not be loaded."); return data; }).then((data) => { if (!controller.signal.aborted) setResult({ data }); }).catch((error) => { if (!controller.signal.aborted) setResult({ error: error.message }); });
    return () => controller.abort();
  }, [hub, scope, revision, target]);
  return <>
    <PageHeader page={page} onRefresh={() => setRevision((current) => current + 1)} actions={target ? <Link className="st-button st-primary" href={target.href}>{target.label}</Link> : undefined} />
    <SummaryCards cards={(result?.data?.metrics ?? (metricLabels[hub] ?? []).map(label=>({label,value:null}))).map((metric,index)=>{const accent=accentFor(metric.label,index);return {label:metric.label,value:scope?.length===0?0:metric.value,accent,icon:accentIcon[accent]};})} loading={scope?.length!==0&&!result} />
    {scope?.length === 0 ? <section className="st-card st-card-body"><p>Select an account to view this overview.</p></section> : result?.error ? <div className="st-error" role="alert">{result.error} <button className="st-button st-small" onClick={() => setRevision((current) => current + 1)}>Retry</button></div> : !result?.data ? <section className="st-card st-card-body" role="status">Loading overview…</section> : <>
      <div className="st-grid st-grid-2" style={{ marginTop: 16 }}><Feed title={result.data.recentTitle} rows={result.data.recent} empty="No records in this scope." href={target.href} accent="blue" /><Feed title={result.data.attentionTitle} rows={result.data.attention} empty="No outstanding checks in this scope." accent="amber" /></div>
      {hub === "maintenance" && <p className="st-muted">Overdue means due before today ({result.data.date}).</p>}
    </>}
  </>;
}
function Feed({ title, rows, empty, href, accent }: { title: string; rows: Item[]; empty: string; href?: string; accent: Accent }) {
  return <section className="st-card st-hub-feed" data-accent={accent}><div className="st-card-head"><h2>{title}</h2>{href && <Link className="st-link" href={href}>View all</Link>}</div><div className="st-card-body">{rows.length ? rows.map((row) => <div className="st-activity-row" key={row.id}><span>{row.title}<small className="st-muted">{alertLabel(row.status, "")}</small></span><Link className="st-link" href={row.href}>Review</Link></div>) : <p className="st-muted">{empty}</p>}</div></section>;
}
