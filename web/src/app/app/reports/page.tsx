"use client";
import Link from "next/link";
import { useState } from "react";
import type { IconType } from "react-icons";
import {
  FiActivity,
  FiAlertTriangle,
  FiChevronRight,
  FiSearch,
  FiBarChart2,
  FiBell,
  FiCalendar,
  FiClock,
  FiMapPin,
  FiNavigation,
  FiPower,
  FiThermometer,
  FiTool,
} from "react-icons/fi";
import PageHeader from "@/components/signature/PageHeader";
import { pageById } from "@/components/signature/navigation";
import styles from "./reports.module.css";

type Report = { title: string; desc: string; href: string; action: string; icon: IconType; tone: string };

/** Reports grouped by the question they answer; every card opens the screen that holds that data. */
const groups: { title: string; intro: string; reports: Report[] }[] = [
  {
    title: "Activity",
    intro: "Where vehicles went and how they were used.",
    reports: [
      { title: "Trip report", desc: "Trips with distance, duration and average speed.", href: "/app/history", action: "Open trips", icon: FiNavigation, tone: "blue" },
      { title: "Stoppage report", desc: "Parking events, idle time and stop locations.", href: "/app/history", action: "Open stops", icon: FiClock, tone: "amber" },
      { title: "Ignition report", desc: "Engine on and off times and operating hours.", href: "/app/history", action: "Open ignition history", icon: FiPower, tone: "green" },
      { title: "Daily report", desc: "Everything a vehicle did on a chosen day.", href: "/app/history", action: "Choose a day", icon: FiCalendar, tone: "violet" },
    ],
  },
  {
    title: "Fleet performance",
    intro: "Totals and trends across the fleet.",
    reports: [
      { title: "Summary report", desc: "Fleet activity, distance and vehicle performance.", href: "/app/analytics", action: "Open summary", icon: FiBarChart2, tone: "blue" },
      { title: "Eco-driving", desc: "Driver behaviour scores and violations.", href: "/app/drivers/performance", action: "Open driver scores", icon: FiActivity, tone: "green" },
    ],
  },
  {
    title: "Safety and alerts",
    intro: "Events that need attention.",
    reports: [
      { title: "Over-speed report", desc: "Speeding alerts by vehicle, time and place.", href: "/app/alerts", action: "Open speeding alerts", icon: FiAlertTriangle, tone: "red" },
      { title: "Events", desc: "Speeding, SOS and custom sensor events.", href: "/app/alerts", action: "Open events", icon: FiBell, tone: "amber" },
      { title: "Sensor report", desc: "Air conditioning and other sensor events.", href: "/app/alerts", action: "Open sensor events", icon: FiThermometer, tone: "violet" },
    ],
  },
  {
    title: "Places and upkeep",
    intro: "Zones, visits and maintenance.",
    reports: [
      { title: "Geofence report", desc: "Zones, visits and boundary activity.", href: "/app/geofences", action: "Open geofences", icon: FiMapPin, tone: "green" },
      { title: "Maintenance", desc: "Service schedules and upcoming work.", href: "/app/maintenance", action: "Open maintenance", icon: FiTool, tone: "blue" },
    ],
  },
];

export default function ReportsPage() {
  const [search, setSearch] = useState("");
  const query = search.trim().toLowerCase();
  const shown = groups
    .map((group) => ({ ...group, reports: group.reports.filter((report) => !query || `${report.title} ${report.desc}`.toLowerCase().includes(query)) }))
    .filter((group) => group.reports.length);
  const total = groups.reduce((sum, group) => sum + group.reports.length, 0);
  return (
    <div className={styles.page}>
      <PageHeader page={pageById("report-library")!} tenant={false} />
      <div className={styles.column}>
        <label className={styles.search}>
          <FiSearch size={16} aria-hidden="true" />
          <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder={`Search ${total} reports`} aria-label="Search reports" />
        </label>
        {!shown.length && <p className={styles.empty}>No reports match &ldquo;{search.trim()}&rdquo;.</p>}
        {shown.map((group) => (
          <section key={group.title} className={styles.group} aria-labelledby={`reports-${group.title}`}>
            <header>
              <h2 id={`reports-${group.title}`}>{group.title}</h2>
              <p>{group.intro}</p>
            </header>
            <div className={styles.panel}>
              {group.reports.map(({ title, desc, href, action, icon: Icon, tone }) => (
                <Link key={title} href={href} className={styles.row} data-tone={tone} aria-label={`${title}: ${action}`}>
                  <span className={styles.icon} aria-hidden="true"><Icon size={16} /></span>
                  <span className={styles.text}>
                    <strong>{title}</strong>
                    <span>{desc}</span>
                  </span>
                  <span className={styles.action}>{action}</span>
                  <FiChevronRight size={16} className={styles.chevron} aria-hidden="true" />
                </Link>
              ))}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
