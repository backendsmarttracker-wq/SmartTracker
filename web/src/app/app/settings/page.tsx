"use client";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import PageHeader from "@/components/signature/PageHeader";
import { pageById } from "@/components/signature/navigation";
import Icon from "@/components/signature/Icon";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { ALERT_SOUNDS } from "../AlertWatcher";
import styles from "./settings.module.css";

const ROLE_LABELS: Record<string, string> = {
  SUPER_ADMIN: "Root superadmin", PLATFORM_SUPER_ADMIN: "Platform superadmin", PLATFORM_ADMIN: "Platform admin",
  TENANT_ADMIN: "Account admin", ADMIN: "Admin", FLEET_MANAGER: "Fleet manager", VIEWER: "Viewer", DRIVER: "Driver", USER: "User",
};
const SECTIONS = [
  { id: "profile", label: "Profile", icon: "users" },
  { id: "appearance", label: "Appearance", icon: "settings" },
  { id: "notifications", label: "Notifications", icon: "bell" },
  { id: "organisation", label: "Organisation", icon: "building", admin: true },
  { id: "help", label: "Help", icon: "help" },
] as const;

/** Personal and workspace settings on one page; each section links to the screen that owns the full feature. */
export default function SettingsPage() {
  const { account, theme, setTheme, sidebarColour, setSidebarColour } = useWorkspace();
  const roles = account.roles ?? [];
  const admin = roles.some((role) => ["SUPER_ADMIN", "PLATFORM_SUPER_ADMIN", "PLATFORM_ADMIN", "TENANT_ADMIN", "ADMIN"].includes(role));
  const sections = useMemo(() => SECTIONS.filter((section) => !("admin" in section) || admin), [admin]);
  const [current, setCurrent] = useState<string>("profile");
  const [sound, setSound] = useState("default");
  useEffect(() => { const timer = setTimeout(() => { try { setSound(localStorage.getItem("st_alert_sound") || "default"); } catch { /* storage unavailable */ } }, 0); return () => clearTimeout(timer); }, []);
  useEffect(() => {
    const observer = new IntersectionObserver((entries) => {
      const visible = entries.filter((entry) => entry.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)[0];
      if (visible) setCurrent(visible.target.id);
    }, { rootMargin: "-20% 0px -60% 0px" });
    sections.forEach((section) => { const element = document.getElementById(section.id); if (element) observer.observe(element); });
    return () => observer.disconnect();
  }, [sections]);
  const chooseSound = (value: string) => { setSound(value); try { localStorage.setItem("st_alert_sound", value); } catch { /* storage unavailable */ } };
  // Platform super administrators carry the effective SUPER_ADMIN authority; only the protected root is "Root".
  const shownRoles = roles.includes("PLATFORM_SUPER_ADMIN") ? roles.filter((role) => role !== "SUPER_ADMIN") : roles;
  const roleLabel = shownRoles.map((role) => ROLE_LABELS[role] ?? role).filter((v, i, all) => all.indexOf(v) === i).join(", ") || "User";

  const linkRow = (href: string, icon: string, title: string, description: string) => (
    <Link className={styles.linkRow} href={href}>
      <span className={styles.linkIcon} aria-hidden="true"><Icon name={icon} size={16} /></span>
      <span><strong>{title}</strong><small>{description}</small></span>
      <span className={styles.chevron} aria-hidden="true">›</span>
    </Link>
  );

  return (
    <>
      <PageHeader page={pageById("settings")!} tenant={false} />
      <div className="st-settings-layout">
        <nav className="st-settings-nav" aria-label="Settings sections">
          {sections.map((section) => (
            <a key={section.id} href={`#${section.id}`} aria-current={current === section.id ? "location" : undefined}>
              <Icon name={section.icon} />{section.label}
            </a>
          ))}
        </nav>
        <div className={styles.stack}>
          <section className="st-card" id="profile">
            <div className="st-card-head"><h2>Profile</h2><Link className="st-button st-small" href="/app/profile">Edit profile</Link></div>
            <div className="st-card-body">
              <dl className={styles.facts}>
                <div><dt>Name</dt><dd>{account.displayName || "—"}</dd></div>
                <div><dt>Email</dt><dd>{account.email || "—"}</dd></div>
                <div><dt>Role</dt><dd>{roleLabel}</dd></div>
                <div><dt>Account</dt><dd>{account.organisationName || (roles.includes("SUPER_ADMIN") ? "Platform (all accounts)" : "—")}</dd></div>
              </dl>
              {linkRow("/app/profile", "key", "Password and sign-in", "Change your password and sign out of other sessions.")}
            </div>
          </section>

          <section className="st-card" id="appearance">
            <div className="st-card-head"><h2>Appearance</h2><span className="st-muted">Saved in this browser</span></div>
            <div className="st-card-body">
              <div className={styles.setting}>
                <span><strong>Theme</strong><small>Light or dark workspace.</small></span>
                <div className={styles.segmented} role="group" aria-label="Theme">
                  {(["light", "dark"] as const).map((value) => <button type="button" key={value} aria-pressed={theme === value} onClick={() => setTheme(value)}>{value === "light" ? "Light" : "Dark"}</button>)}
                </div>
              </div>
              <div className={styles.setting}>
                <span><strong>Sidebar colour</strong><small>Brand blue or a neutral sidebar.</small></span>
                <div className={styles.segmented} role="group" aria-label="Sidebar colour">
                  {(["blue", "white"] as const).map((value) => <button type="button" key={value} aria-pressed={sidebarColour === value} onClick={() => setSidebarColour(value)}>{value === "blue" ? "Blue" : "Neutral"}</button>)}
                </div>
              </div>
            </div>
          </section>

          <section className="st-card" id="notifications">
            <div className="st-card-head"><h2>Notifications</h2></div>
            <div className="st-card-body">
              <div className={styles.setting}>
                <span><strong>Alert sound</strong><small>Played when a new alert arrives in this browser.</small></span>
                <select className="st-input" aria-label="Alert sound" value={sound} onChange={(event) => chooseSound(event.target.value)}>
                  {ALERT_SOUNDS.map((item) => <option key={item.id} value={item.id}>{item.label}</option>)}
                </select>
              </div>
              {linkRow("/app/alerts?view=preferences", "bell", "My notification preferences", "Choose which alerts reach you in the app and by email.")}
              {admin && linkRow("/app/control/alert-rules", "alert", "Alert rules", "Power cut, tamper, geofence, POI, overspeed and other rules for each account.")}
            </div>
          </section>

          {admin && <section className="st-card" id="organisation">
            <div className="st-card-head"><h2>Organisation</h2></div>
            <div className="st-card-body">
              {linkRow("/app/settings/accounts", "building", "Accounts", "Accounts and subaccounts, plans and vehicle limits.")}
              {linkRow("/app/settings/licences", "key", "Licences", "Licence packs and seat assignment.")}
              {linkRow("/app/whitelabel", "building", "Brand settings", "Logo, colours and the name shown to your users.")}
              {linkRow("/app/settings/custom-fields", "settings", "Custom fields", "Extra fields on vehicles and drivers.")}
              {roles.includes("SUPER_ADMIN") && linkRow("/admin/overview", "shield", "Platform administration", "Platform overview, users, modules and audit logs.")}
            </div>
          </section>}

          <section className="st-card" id="help">
            <div className="st-card-head"><h2>Help</h2></div>
            <div className="st-card-body">
              {linkRow("/app/support", "help", "Support", "Guides, contact and system status.")}
            </div>
          </section>
        </div>
      </div>
    </>
  );
}
