"use client";
import { useCallback, useEffect, useRef, useState, type MouseEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { FiChevronDown, FiLogOut, FiX } from "react-icons/fi";
import BrandMark from "@/components/BrandMark";
import { canOpenPage } from "./access";
import RailIcon from "./RailIcon";
import { pageById, type HubDefinition, type PageDefinition } from "./navigation";
import type { WorkspaceAccount } from "./WorkspaceContext";

export type RailItem = { id: string; title: string; icon: string } & (
  | { href: string; hub?: undefined }
  | { hub: HubDefinition; href?: undefined }
);

/** Short enough to feel immediate, long enough to ignore a pointer crossing the rail. */
const OPEN_DELAY = 80;
const CLOSE_DELAY = 160;

/** Top-level sections by purpose. A section that is not listed joins Operations. */
const GROUPS = [
  { title: "Monitor", ids: ["dashboard", "live", "history"] },
  { title: "Operations", ids: ["control", "fuel", "video", "maintenance"] },
  { title: "Insights", ids: ["reports"] },
  { title: "System", ids: ["settings", "support", "admin"] },
];
const groupOf = (id: string) => GROUPS.find((group) => group.ids.includes(id))?.title ?? "Operations";

const opensElsewhere = (event: MouseEvent) => event.ctrlKey || event.metaKey || event.shiftKey || event.altKey;

/**
 * Main navigation. On desktop it is an icon rail that widens over the page on hover, keyboard focus or touch, so the
 * page never moves. On phones the same markup is the slide-in drawer (`mobile`).
 */
export default function NavRail({
  items,
  activeId,
  page,
  account,
  home,
  mobile,
  onCloseMobile,
  onNavigate,
  onSignOut,
}: {
  items: RailItem[];
  activeId?: string;
  page?: PageDefinition;
  account: WorkspaceAccount | null;
  home: string;
  mobile: boolean;
  onCloseMobile: () => void;
  onNavigate: () => void;
  onSignOut: () => void;
}) {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  /** undefined = untouched, so the active section shows (keyboard, touch, phone); null = every section folded. */
  const [chosen, setChosen] = useState<string | null | undefined>(undefined);
  const [wasMobile, setWasMobile] = useState(mobile);
  if (wasMobile !== mobile) {
    setWasMobile(mobile);
    setChosen(undefined);
  }
  const expanded = chosen === undefined ? activeId : chosen;
  const shown = open || mobile;
  const aside = useRef<HTMLElement>(null),
    list = useRef<HTMLElement>(null),
    timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined),
    openingTap = useRef(false),
    quietFocus = useRef(false);

  const close = useCallback(() => {
    clearTimeout(timer.current);
    // A focused child is about to be hidden: keep the keyboard position on its section row.
    const focused = document.activeElement;
    const group = aside.current?.contains(focused) ? focused?.closest(".st-rail-children")?.parentElement : null;
    if (group) {
      quietFocus.current = true;
      group.querySelector<HTMLElement>("button")?.focus({ preventScroll: true });
      quietFocus.current = false;
    }
    if (list.current) list.current.scrollTop = 0;
    setOpen(false);
    setChosen(undefined);
  }, []);

  useEffect(() => () => clearTimeout(timer.current), []);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => {
      if (!aside.current?.contains(event.target as Node)) close();
    };
    const escape = (event: KeyboardEvent) => {
      if (event.key === "Escape") close();
    };
    document.addEventListener("pointerdown", outside);
    document.addEventListener("keydown", escape);
    return () => {
      document.removeEventListener("pointerdown", outside);
      document.removeEventListener("keydown", escape);
    };
  }, [open, close]);
  // Bring a section the user just opened into view on short screens.
  useEffect(() => {
    const nav = list.current;
    const section = chosen && nav?.querySelector<HTMLElement>(`#st-rail-${chosen}`)?.parentElement;
    if (!nav || !section) return;
    const view = nav.getBoundingClientRect(),
      box = section.getBoundingClientRect();
    if (box.top < view.top) nav.scrollTop += box.top - view.top;
    else if (box.bottom > view.bottom) nav.scrollTop += Math.min(box.bottom - view.bottom + 8, box.top - view.top);
  }, [chosen]);

  function later(action: () => void, delay: number) {
    clearTimeout(timer.current);
    timer.current = setTimeout(action, delay);
  }
  function toggle(id: string) {
    setChosen(shown && expanded === id ? null : id);
    if (!mobile) {
      clearTimeout(timer.current);
      setOpen(true);
    }
  }
  function followed(event: MouseEvent) {
    // Opening a link in a new tab or window leaves the menu as it is.
    if (opensElsewhere(event)) return;
    close();
    onNavigate();
  }
  function openChild(event: MouseEvent, target: PageDefinition) {
    followed(event);
    if (!target.group || opensElsewhere(event)) return;
    try {
      const saved = pageById(
        localStorage.getItem(`st-tab:${account?.id}:${target.hub ?? "workspace"}:${target.group}`) ?? "",
      );
      if (saved && saved.group === target.group && saved.hub === target.hub && saved.id !== target.id) {
        event.preventDefault();
        router.push(saved.href);
      }
    } catch {
      /* Open the group's first tab if storage is unavailable. */
    }
  }

  const groups = GROUPS.map(({ title }) => ({ title, items: items.filter((item) => groupOf(item.id) === title) })).filter((group) => group.items.length);
  return (
    <aside
      ref={aside}
      className="st-sidebar"
      data-open={open && !mobile ? "true" : undefined}
      onPointerEnter={(event) => {
        if (mobile || event.pointerType === "touch" || event.buttons) return;
        later(() => {
          // Every row stays under the pointer: hovering opens the menu without unfolding a section.
          if (!open) setChosen(null);
          setOpen(true);
        }, OPEN_DELAY);
      }}
      onPointerLeave={(event) => {
        if (mobile || event.pointerType === "touch") return;
        // A keyboard user keeps the menu when the pointer merely passes over it.
        if (open && aside.current?.querySelector(":focus-visible")) clearTimeout(timer.current);
        else later(close, CLOSE_DELAY);
      }}
      onFocus={(event) => {
        if (mobile || quietFocus.current || !event.target.matches(":focus-visible")) return;
        clearTimeout(timer.current);
        setOpen(true);
      }}
      onBlur={(event) => {
        const next = event.relatedTarget as Node | null;
        if (!mobile && next && !aside.current?.contains(next) && !aside.current?.matches(":hover")) close();
      }}
      onPointerDownCapture={(event) => {
        openingTap.current = event.pointerType === "touch" && !open && !mobile;
      }}
      onPointerCancel={() => {
        openingTap.current = false;
      }}
      onClickCapture={(event) => {
        // The first tap on the closed rail only opens it: the labels were not visible yet.
        if (!openingTap.current) return;
        openingTap.current = false;
        event.preventDefault();
        event.stopPropagation();
        const group = (event.target as Element).closest<HTMLElement>("[data-group]")?.dataset.group;
        if (group) setChosen(group);
        setOpen(true);
      }}
    >
      <div className="st-sidebar-brand">
        <Link href={home} className="st-brand" aria-label="Smart Tracker home" onClick={followed}>
          <BrandMark size={36} />
        </Link>
      </div>
      <div className="st-drawer-title">
        <Link href={home} className="st-brand" aria-label="Smart Tracker home" onClick={followed}>
          <BrandMark size={32} />
        </Link>
        <button type="button" className="st-icon-button" aria-label="Close navigation" onClick={onCloseMobile}>
          <FiX />
        </button>
      </div>
      <nav ref={list} aria-label="Main navigation">
        {groups.map((group) => (
        <div key={group.title} className="st-rail-group" role="group" aria-label={group.title}>
        <div className="st-rail-heading" aria-hidden="true"><span>{group.title}</span></div>
        {group.items.map((item) => {
          const active = activeId === item.id;
          const className = `st-rail-item${active ? " is-active" : ""}`;
          if (!item.hub)
            return (
              <div key={item.id}>
                <Link
                  href={item.href}
                  className={className}
                  aria-label={item.title}
                  aria-current={active ? "page" : undefined}
                  onClick={followed}
                >
                  <RailIcon name={item.icon} />
                  <span>{item.title}</span>
                </Link>
              </div>
            );
          const isOpen = shown && expanded === item.id;
          return (
            <div key={item.id} data-group={item.id}>
              <button
                type="button"
                className={className}
                aria-label={item.title}
                aria-expanded={isOpen}
                aria-controls={`st-rail-${item.id}`}
                aria-current={active ? "true" : undefined}
                onClick={() => toggle(item.id)}
              >
                <RailIcon name={item.icon} />
                <span>{item.title}</span>
                <FiChevronDown className="st-rail-chevron" aria-hidden="true" size={16} />
              </button>
              <div id={`st-rail-${item.id}`} className="st-rail-children" role="group" aria-label={item.title} hidden={!isOpen}>
                {item.hub.items.map((child) => {
                  const target = pageById(child.page)!;
                  if (account && !canOpenPage(account, target)) return null;
                  const current =
                    target.id === page?.id ||
                    Boolean(target.group && target.hub === page?.hub && target.group === page?.group);
                  return (
                    <Link
                      key={child.page}
                      href={target.href}
                      className={current ? "is-active" : undefined}
                      aria-current={current ? "page" : undefined}
                      onClick={(event) => openChild(event, target)}
                    >
                      {child.title}
                    </Link>
                  );
                })}
              </div>
            </div>
          );
        })}
        </div>
        ))}
      </nav>
      <div className="st-rail-foot">
        <button type="button" className="st-rail-item st-rail-signout" aria-label="Sign out" onClick={onSignOut}>
          <FiLogOut size={20} aria-hidden="true" />
          <span>Sign out</span>
        </button>
      </div>
    </aside>
  );
}
