"use client";
import type { CSSProperties } from "react";
import Link from "next/link";
import { FiChevronRight, FiLogOut, FiMoon, FiSearch, FiSun } from "react-icons/fi";
import { primaryRoleLabel } from "@/lib/roleLabels";
import { canOpenPage } from "./access";
import Icon from "./Icon";
import { additionalPages, hubs, pageById, type PageDefinition } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import styles from "./MoreMenu.module.css";

type Entry = { title: string; icon: string; page: PageDefinition };
type Section = { title: string; hue: string; entries: Entry[] };

const HUES: Record<string, string> = { control: "#1d4ed8", fuel: "#0d9488", video: "#7c3aed", maintenance: "#d97706", reports: "#0284c7", admin: "#475569" };
const entry = (id: string): Entry => {
  const page = pageById(id)!;
  return { title: page.title, icon: page.icon, page };
};
const hubSection = (id: string): Section => {
  const hub = hubs.find((item) => item.id === id)!;
  return { title: hub.title, hue: HUES[id], entries: hub.items.map((item) => ({ title: item.title, icon: item.icon, page: pageById(item.page)! })) };
};
/** Pages without a section of their own, minus those listed elsewhere on this screen. */
const OTHER = additionalPages.filter((page) => !page.hub && !page.admin && !["fleet", "more", "profile", "tenant-licence-consumption", "tenant-licence-catalogue"].includes(page.id));

const SECTIONS: Section[] = [
  { title: "Monitor", hue: "#1d4ed8", entries: ["dashboard", "live", "fleet", "history"].map(entry) },
  hubSection("control"),
  hubSection("fuel"),
  hubSection("video"),
  hubSection("maintenance"),
  hubSection("reports"),
  { title: "Tools", hue: "#be185d", entries: OTHER.map((page) => ({ title: page.group ?? page.title, icon: page.icon, page })) },
  hubSection("admin"),
  { title: "Account", hue: "#475569", entries: ["profile", "settings", "support"].map(entry) },
];

/** Every place this account can go, on one page. Phones reach it from the last tab. */
export default function MoreMenu() {
  const { account, theme, setTheme, signOut, openSearch } = useWorkspace();
  const sections = SECTIONS.map((section) => ({ ...section, entries: section.entries.filter((item) => canOpenPage(account, item.page)) })).filter((section) => section.entries.length);
  const initials = account.displayName.split(/\s+/).slice(0, 2).map((part) => part[0]).join("").toUpperCase();
  const dark = theme === "dark";
  return (
    <div className={styles.menu}>
      <h1 className={styles.hidden}>More</h1>
      <Link href="/app/profile" className={styles.profile}>
        <span className="st-avatar" aria-hidden="true">{initials}</span>
        <span>
          <strong>{account.displayName}</strong>
          <small>{account.demo ? "Demo" : primaryRoleLabel(account.roles)}</small>
        </span>
        <FiChevronRight aria-hidden="true" />
      </Link>
      <button type="button" className={styles.search} onClick={openSearch}>
        <FiSearch aria-hidden="true" />
        Search vehicles, pages, IMEI…
      </button>
      {sections.map((section) => (
        <section key={section.title} className={styles.section} aria-label={section.title} style={{ "--hue": section.hue } as CSSProperties}>
          <h2>{section.title}</h2>
          <ul>
            {section.entries.map((item) => (
              <li key={item.page.id}>
                <Link href={item.page.href}>
                  <span aria-hidden="true"><Icon name={item.icon} size={21} /></span>
                  {item.title}
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ))}
      <div className={styles.foot}>
        <button type="button" onClick={() => setTheme(dark ? "light" : "dark")}>
          {dark ? <FiSun aria-hidden="true" /> : <FiMoon aria-hidden="true" />}
          {dark ? "Light mode" : "Dark mode"}
        </button>
        <button type="button" className={styles.signOut} onClick={signOut}>
          <FiLogOut aria-hidden="true" />
          Sign out
        </button>
      </div>
    </div>
  );
}
