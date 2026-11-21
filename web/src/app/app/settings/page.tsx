"use client";
import Link from "next/link";
import PageHeader from "@/components/signature/PageHeader";
import { pageById } from "@/components/signature/navigation";
import Icon from "@/components/signature/Icon";
import { useWorkspace } from "@/components/signature/WorkspaceContext";

export default function SettingsPage() {
  const { theme, setTheme, sidebarColour, setSidebarColour } = useWorkspace();
  return (
    <>
      <PageHeader page={pageById("settings")!} tenant={false} />
      <div className="st-settings-layout">
        <nav className="st-settings-nav" aria-label="Settings sections">
          <a href="#appearance" aria-current="location">
            <Icon name="settings" />
            Appearance
          </a>
          <Link href="/app/profile">
            <Icon name="users" />
            Profile
          </Link>
          <Link href="/app/whitelabel">
            <Icon name="building" />
            Brand settings
          </Link>
          <Link href="/app/settings/accounts"><Icon name="building" />Accounts</Link>
          <Link href="/app/settings/licences"><Icon name="key" />Licences</Link>
          <Link href="/app/support">
            <Icon name="help" />
            Support
          </Link>
        </nav>
        <section className="st-card" id="appearance">
          <div className="st-card-head">
            <h2>Appearance</h2>
            <span className="st-muted">This browser</span>
          </div>
          <div className="st-card-body st-form-stack">
            <fieldset><legend>Theme</legend><div className="st-toolbar-right">{(["light", "dark"] as const).map((value) => <button type="button" className={`st-button${theme === value ? " st-primary" : ""}`} key={value} aria-pressed={theme === value} onClick={() => setTheme(value)}>{value === "light" ? "Light" : "Dark"}</button>)}</div></fieldset>
            <fieldset><legend>Sidebar colour</legend><div className="st-toolbar-right">{(["blue", "white"] as const).map((value) => <button type="button" className={`st-button${sidebarColour === value ? " st-primary" : ""}`} key={value} aria-pressed={sidebarColour === value} onClick={() => setSidebarColour(value)}>{value === "blue" ? "Blue" : "Neutral"}</button>)}</div></fieldset>
            <p className="st-muted">
              Manage your name and account details in{" "}
              <Link className="st-link" href="/app/profile">
                Profile
              </Link>
              .
            </p>
          </div>
        </section>
      </div>
    </>
  );
}
