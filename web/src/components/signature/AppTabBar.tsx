"use client";
import type { CSSProperties } from "react";
import Link from "next/link";
import type { IconType } from "react-icons";
import {
  PiBellSimple, PiBellSimpleFill, PiChartBar, PiChartBarFill, PiClockCounterClockwise, PiClockCounterClockwiseFill, PiDotsNineBold,
  PiHeadset, PiHeadsetFill, PiMapTrifold, PiMapTrifoldFill, PiSquaresFour, PiSquaresFourFill, PiTruck, PiTruckFill,
} from "react-icons/pi";
import { canOpenPage } from "./access";
import { pageById } from "./navigation";
import type { WorkspaceAccount } from "./WorkspaceContext";

type Tab = { id: string; label: string; icon: IconType; active: IconType };

/** In order of preference; the first four this account may open are shown, then More. */
const TABS: Tab[] = [
  { id: "dashboard", label: "Dashboard", icon: PiSquaresFour, active: PiSquaresFourFill },
  { id: "live", label: "Map", icon: PiMapTrifold, active: PiMapTrifoldFill },
  { id: "fleet", label: "Fleet", icon: PiTruck, active: PiTruckFill },
  { id: "alerts", label: "Alerts", icon: PiBellSimple, active: PiBellSimpleFill },
  { id: "history", label: "History", icon: PiClockCounterClockwise, active: PiClockCounterClockwiseFill },
  { id: "report-library", label: "Reports", icon: PiChartBar, active: PiChartBarFill },
  { id: "support", label: "Support", icon: PiHeadset, active: PiHeadsetFill },
];

function appTabs(account: WorkspaceAccount | null) {
  return TABS.map((tab) => ({ ...tab, page: pageById(tab.id)! })).filter((tab) => canOpenPage(account, tab.page)).slice(0, 4);
}

/** True on a page the tab bar opens directly, where the top bar needs no way back. */
export function isTabPage(account: WorkspaceAccount | null, pathname: string) {
  return pathname === "/app/more" || appTabs(account).some((tab) => tab.page.href === pathname);
}

/** Phones: the main navigation, always on screen. Everything without a tab of its own is under More. */
export default function AppTabBar({ account, pathname, unread }: { account: WorkspaceAccount | null; pathname: string; unread: number }) {
  const tabs = appTabs(account);
  const current = tabs.findIndex((tab) => tab.page.href === pathname);
  const more = current < 0;
  const place = { "--tab": more ? tabs.length : current, "--tabs": tabs.length + 1 } as CSSProperties;
  return (
    <nav className="st-tabbar" aria-label="Main navigation" style={place}>
      <i aria-hidden="true" />
      {tabs.map((tab, index) => {
        const active = index === current, Glyph = active ? tab.active : tab.icon, badge = tab.id === "alerts" && unread > 0;
        return (
          <Link key={tab.id} href={tab.page.href} className={active ? "is-active" : undefined} aria-current={active ? "page" : undefined} aria-label={badge ? `${tab.label}, ${unread} unread` : undefined}>
            <span aria-hidden="true">
              <Glyph size={23} />
              {badge && <em className="st-tab-badge">{unread > 99 ? "99+" : unread}</em>}
            </span>
            {tab.label}
          </Link>
        );
      })}
      <Link href="/app/more" className={more ? "is-active" : undefined} aria-current={pathname === "/app/more" ? "page" : undefined}>
        <span aria-hidden="true"><PiDotsNineBold size={23} /></span>
        More
      </Link>
    </nav>
  );
}
