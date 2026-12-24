"use client";
import Link from "next/link";
import { useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { useWorkspace } from "./WorkspaceContext";
import { FiMoreHorizontal, FiRefreshCw } from "react-icons/fi";
import Icon from "./Icon";
import TenantPicker from "./TenantPicker";
import { groupPages, pageHeading, type PageDefinition } from "./navigation";
import { canOpenPage } from "./access";

type Heading = ReturnType<typeof pageHeading>;
/** Heading of the mounted page. It can be more specific than its route, e.g. the name of one report. */
let mountedHeading: Heading | null = null;
const headingListeners = new Set<() => void>();
function publishHeading(next: Heading | null) {
  mountedHeading = next;
  headingListeners.forEach((listener) => listener());
}
function subscribeHeading(listener: () => void) {
  headingListeners.add(listener);
  return () => void headingListeners.delete(listener);
}

/** Section and page title for the top bar, the only place they are visible. */
export function TopbarTitle({ page, path }: { page?: PageDefinition; path?: string }) {
  const mounted = useSyncExternalStore(subscribeHeading, () => mountedHeading, () => null);
  const { title, context } = mounted ?? pageHeading(page, path);
  return (
    <div className="st-top-title">
      {context && <span>{context}</span>}
      <strong title={title}>{title}</strong>
    </div>
  );
}

export default function PageHeader({
  page,
  actions,
  onRefresh,
  tenant = true,
}: {
  page: PageDefinition;
  actions?: ReactNode;
  onRefresh?: () => void;
  tenant?: boolean;
}) {
  const { account } = useWorkspace();
  const tabs = groupPages(page).filter((tab) => canOpenPage(account, tab));
  const { title, context } = pageHeading(page);
  const picker = tenant && !page.admin;
  const hasActions = Boolean(picker || onRefresh || actions);
  useLayoutEffect(() => {
    const heading = { title, context };
    publishHeading(heading);
    return () => {
      // The next page may already have published its own heading.
      if (mountedHeading === heading) publishHeading(null);
    };
  }, [title, context]);
  useEffect(() => {
    if (!page.group) return;
    try {
      localStorage.setItem(
        `st-tab:${account.id}:${page.hub ?? "workspace"}:${page.group}`,
        page.id,
      );
    } catch {
      /* Keep navigation usable without browser storage. */
    }
  }, [account.id, page.group, page.hub, page.id]);
  const [more, setMore] = useState(false);
  const overflow = useRef<HTMLDetailsElement>(null);
  return (
    <header className={`st-page-header${tabs.length ? " has-tabs" : ""}${tabs.length || hasActions ? "" : " is-empty"}`} data-page={page.id} data-page-kind={page.title === "Overview" ? "overview" : page.id.includes("settings") ? "settings" : "workspace"}>
      <h1>{title}</h1>
      {tabs.length > 0 && (
        <nav
          className="st-tabs"
          aria-label={page.group}
          onKeyDown={(event) => {
            if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key))
              return;
            const links = [
                ...event.currentTarget.querySelectorAll<HTMLAnchorElement>("a"),
              ],
              current = links.indexOf(
                document.activeElement as HTMLAnchorElement,
              );
            if (current < 0) return;
            event.preventDefault();
            const next =
              event.key === "Home"
                ? 0
                : event.key === "End"
                  ? links.length - 1
                  : (current +
                      (event.key === "ArrowRight" ? 1 : -1) +
                      links.length) %
                    links.length;
            links[next].focus();
            links[next].click();
          }}
        >
          {tabs.map((tab) => (
            <Link
              key={tab.id}
              href={tab.href}
              className={page.id === tab.id ? "is-active" : ""}
              aria-current={page.id === tab.id ? "page" : undefined}
            >
              <Icon name={tab.icon} size={15} />
              {tab.title}
            </Link>
          ))}
        </nav>
      )}
      {hasActions && (
        <div className="st-page-actions">
          {picker && <TenantPicker />}
          {onRefresh && (
            <button
              className="st-icon-button"
              aria-label={`Refresh ${page.title}`}
              onClick={onRefresh}
            >
              <FiRefreshCw />
            </button>
          )}
          {actions && <div className="st-header-actions">{actions}</div>}
          {actions && (
            <details
              ref={overflow}
              className="st-header-overflow"
              open={more}
              onToggle={(event) => setMore(event.currentTarget.open)}
            >
              <summary className="st-button">
                <FiMoreHorizontal />
                More
              </summary>
              <div className="st-popover" onClick={(event)=>{if((event.target as Element).closest("button,a"))setMore(false);}}>{more && actions}</div>
            </details>
          )}
        </div>
      )}
    </header>
  );
}
