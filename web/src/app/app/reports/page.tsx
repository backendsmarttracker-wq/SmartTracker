"use client";
import Link from "next/link";
import { useEffect, useState } from "react";
import { FiArrowRight, FiCheck, FiClock, FiLock, FiSearch } from "react-icons/fi";
import PageHeader from "@/components/signature/PageHeader";
import Icon from "@/components/signature/Icon";
import ReportWorkspace from "@/components/signature/ReportWorkspace";
import { pageById } from "@/components/signature/navigation";
import { reportLibrary, reportCategories } from "@/components/signature/reportLibrary";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { canReadModule } from "@/components/signature/access";
import { useSearchParams, useRouter } from "next/navigation";
import styles from "./reports.module.css";

export default function ReportsPage() {
  const { account } = useWorkspace(); const params = useSearchParams(), router = useRouter();
  const [search, setSearch] = useState(""), [chosen, setChosen] = useState(""); const selected = reportLibrary.find((report) => report.kind === params.get("type"));
  const [scheduled, setScheduled] = useState<Record<string, string>>({});
  const canSchedule = account.roles.includes("SUPER_ADMIN") || account.moduleAccess?.reports === "WRITE";
  useEffect(() => {
    const controller = new AbortController();
    const load = async () => {
      const result: Record<string, string> = {};
      for (let page = 0, pages = 1; page < pages; page++) {
        const response = await fetch(`/api/report-schedules?area=reports&status=ACTIVE&size=100&page=${page}`, { signal: controller.signal });
        if (!response.ok) return;
        const body = await response.json(); pages = body.totalPages ?? 1;
        for (const row of body.content ?? []) result[row.reportKind] = String(row.frequency).toLowerCase();
      }
      if (!controller.signal.aborted) setScheduled(result);
    };
    void load().catch(() => {}); return () => controller.abort();
  }, []);
  if (selected && canReadModule(account, selected.module)) return <div className={styles.page}><div><Link className="st-button" href="/app/reports">Back to report library</Link></div><ReportWorkspace key={selected.kind} id="report-library" initialKind={selected.kind} /></div>;
  const query = search.trim().toLowerCase();
  const sections = reportCategories.map((category) => ({ ...category, reports: reportLibrary.filter((report) => report.category === category.id && (!query || `${report.title} ${report.description}`.toLowerCase().includes(query))) })).filter((category) => category.reports.length);
  const matching = sections.reduce((sum, category) => sum + category.reports.length, 0);
  // A search that empties the chosen category falls back to every match instead of a blank page.
  const active = sections.some((category) => category.id === chosen) ? chosen : "";
  const run = (kind: string) => router.push(`/app/reports?type=${encodeURIComponent(kind)}`);
  return <div className={styles.page}><PageHeader page={pageById("report-library")!} actions={<Link className="st-button" href="/app/reports/schedules">Scheduled reports</Link>} />
    <div className={styles.top}><div className={styles.chips} role="group" aria-label="Report categories"><button type="button" aria-pressed={!active} onClick={() => setChosen("")}>All : {matching}</button>{sections.map((category) => <button key={category.id} type="button" aria-pressed={active === category.id} onClick={() => setChosen(category.id)}>{category.title} : {category.reports.length}</button>)}</div><label className={styles.search}><FiSearch /><input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Search reports" aria-label="Search reports" /></label></div>
      {!sections.length && <p className={styles.empty}>No reports match “{search.trim()}”.</p>}
      {sections.filter((category) => !active || category.id === active).map((category) => <section key={category.id} id={`report-category-${category.id}`} className={styles.section} aria-labelledby={`report-heading-${category.id}`}><header><h2 id={`report-heading-${category.id}`}>{category.title}</h2><p>{category.description}</p></header><div className={styles.grid}>
        {category.reports.map((report) => { const allowed = canReadModule(account, report.module); return <article key={report.kind} className={styles.card} data-locked={!allowed}>
          <button className={styles.body} disabled={!allowed} onClick={() => run(report.kind)}><span className={styles.icon}><Icon name={report.icon} size={17} /></span><span className={styles.text}><strong>{report.title}</strong><span>{allowed ? report.description : `Needs the ${report.module} module. Ask an administrator to enable it.`}</span></span></button>
          <footer>{allowed ? <>{scheduled[report.kind] ? <span className={styles.scheduled}><FiCheck size={14} />Scheduled, {scheduled[report.kind]}</span> : canSchedule ? <Link className={styles.quiet} href={`/app/reports/schedules?report=${encodeURIComponent(report.kind)}`}><FiClock size={15} />Schedule</Link> : <span />}<button className={styles.run} onClick={() => run(report.kind)}>Run report<FiArrowRight size={15} /></button></> : <><span className={styles.badge}><FiLock size={12} />{report.module}</span><span>Not available</span></>}</footer>
        </article>; })}
      </div></section>)}
  </div>;
}
