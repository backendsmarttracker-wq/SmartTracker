"use client";
import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import {
  FiChevronLeft,
  FiHelpCircle,
  FiLogOut,
  FiMoon,
  FiSearch,
  FiSun,
  FiUser,
  FiX,
} from "react-icons/fi";
import { LuSparkles } from "react-icons/lu";
import AlertWatcher from "@/app/app/AlertWatcher";
import FleetAiAssistant from "@/app/app/FleetAiAssistant";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { useAdminAuthStore } from "@/admin/store/useAdminAuthStore";
import {
  WorkspaceContext,
  type WorkspaceAccount,
  type Tenant,
} from "./WorkspaceContext";
import {
  hubs,
  pages,
  additionalPages,
  pageAtPath,
} from "./navigation";
import { rowsFrom, textOf, vehicleName, type DataRow } from "./data";
import Icon from "./Icon";
import AppTabBar, { isTabPage } from "./AppTabBar";
import NavRail, { type RailItem } from "./NavRail";
import PageHeader, { TopbarTitle } from "./PageHeader";
import { primaryRoleLabel } from "@/lib/roleLabels";
import "./signature.css";
import "./surfaces.css";
import "./map-panels.css";
import "./frame.css";
import "./phone.css";
import { canOpenPage, canReadModule } from "./access";
import { clearScopedReads } from "@/lib/scopedReadCache";
import {
  clearSessionProfile,
  readSessionProfile,
  sameProfile,
  subscribeSessionProfile,
  writeSessionProfile,
} from "@/lib/sessionProfile";

const anonymousAccount: WorkspaceAccount = { id: "", displayName: "Account", email: "", roles: [] };
const noProfile = () => null;
/** Names of accounts resolved outside the first tenants page, shared for the page view. */
const tenantNames = new Map<string, Promise<Tenant | null>>();

export default function WorkspaceShell({
  children,
  mode = "client",
}: {
  children: ReactNode;
  mode?: "client" | "admin";
}) {
  const admin = mode === "admin",
    pathname = usePathname(),
    router = useRouter();
  const page = pageAtPath(pathname),
    map =
      pathname === "/app/map" ||
      pathname === "/app/history" ||
      pathname === "/admin/map";
  /** Pages that fill the frame and scroll inside themselves. */
  const fullFrame = map || pathname === "/app/fleet";
  const sessionMode = admin ? "admin" : "client";
  // Render straight from the tab's cached profile; the server profile below revalidates it.
  const cachedAccount = useSyncExternalStore(
    subscribeSessionProfile,
    () => readSessionProfile(sessionMode),
    noProfile,
  );
  const [verifiedAccount, setVerifiedAccount] = useState<WorkspaceAccount | null>(null),
    [sessionError, setSessionError] = useState(""),
    [error, setError] = useState(""),
    [revision, setRevision] = useState(0),
    [theme, setTheme] = useState<"light" | "dark">("light"),
    [frameReady, setFrameReady] = useState(false),
    [sidebarColour, setSidebarColour] = useState<"blue" | "white">("white"),
    [tenants, setTenants] = useState<Tenant[]>([]),
    [extraTenants, setExtraTenants] = useState<Tenant[]>([]),
    [scope, setScope] = useState<string[] | null>(null),
    [unread, setUnread] = useState(0),
    [palette, setPalette] = useState(false),
    [assistantOpen, setAssistantOpen] = useState(false),
    [query, setQuery] = useState(""),
    [searchRows, setSearchRows] = useState<DataRow[]>([]),
    [searchError, setSearchError] = useState(""),
    [searching, setSearching] = useState(false);
  const account = verifiedAccount ?? cachedAccount;
  const paletteRef = useRef<HTMLDivElement>(null);
  const resultsRef = useRef<HTMLDivElement>(null);
  const impersonating = useAdminAuthStore((state) => state.impersonating),
    stopImpersonation = useAdminAuthStore((state) => state.stopImpersonation);
  useEffect(() => {
    let active = true;
    const controller = new AbortController();
    async function loadSession() {
      for (let attempt = 0; attempt < 3; attempt++) {
        try {
          const response = await fetch(
            admin ? "/api/admin/session" : "/api/auth/me",
            { cache: "no-store", signal: controller.signal },
          );
          if (![502, 503, 504].includes(response.status) || attempt === 2)
            return response;
        } catch (cause) {
          if (controller.signal.aborted || attempt === 2) throw cause;
        }
        await new Promise<void>((resolve, reject) => {
          const timer = setTimeout(done, 500 * (attempt + 1));
          function done() {
            controller.signal.removeEventListener("abort", abort);
            resolve();
          }
          function abort() {
            clearTimeout(timer);
            reject(new DOMException("Aborted", "AbortError"));
          }
          controller.signal.addEventListener("abort", abort, { once: true });
        });
      }
      throw Error("Your workspace could not be loaded. Please retry.");
    }
    void loadSession()
      .then(async (response) => {
        if (admin && (response.status === 401 || response.status === 403)) {
          // Signed out → normal sign-in; signed in without platform rights → back to the fleet workspace.
          if (response.status === 401) {
            clearSessionProfile();
            router.replace(`/login?next=${encodeURIComponent(window.location.pathname)}`);
          } else router.replace("/app/dashboard");
          return;
        }
        if (
          !admin &&
          (await redirectIfUnauthorized(response, { verifySession: false }))
        )
          return;
        if (!response.ok)
          throw Error("Your workspace could not be loaded. Please retry.");
        const data = await response.json();
        if (active) {
          const next: WorkspaceAccount = {
            id: String(data.id ?? ""),
            displayName:
              data.displayName ?? data.name ?? data.email ?? "Account",
            email: data.email ?? "",
            roles: Array.isArray(data.roles) ? data.roles : [],
            moduleAccess:
              data.moduleAccess && typeof data.moduleAccess === "object"
                ? data.moduleAccess
                : undefined,
            demo: data.demo === true,
            ...(data.organisationId != null ? { organisationId: String(data.organisationId) } : {}),
            ...(data.organisationName ? { organisationName: String(data.organisationName) } : {}),
          };
          // Keep the same object when nothing changed so context consumers do not re-render.
          setVerifiedAccount((previous) => (sameProfile(previous, next) ? previous : next));
          writeSessionProfile(admin ? "admin" : "client", next);
          setSessionError("");
        }
      })
      .catch((cause) => {
        // A cached profile keeps the workspace usable through 5xx/network blips; the retry loop revalidates.
        if (active && cause.name !== "AbortError") setSessionError(cause.message);
      });
    return () => {
      active = false;
      controller.abort();
    };
  }, [admin, revision, router]);
  useEffect(() => {
    if (!sessionError) return;
    function retry() {
      if (document.visibilityState === "visible")
        setRevision((value) => value + 1);
    }
    const timer = setInterval(retry, 15000);
    window.addEventListener("online", retry);
    window.addEventListener("focus", retry);
    return () => {
      clearInterval(timer);
      window.removeEventListener("online", retry);
      window.removeEventListener("focus", retry);
    };
  }, [sessionError]);
  useEffect(() => {
    const refreshProfile = () => { clearScopedReads(); setRevision((value) => value + 1); };
    window.addEventListener("st:profile-updated", refreshProfile);
    return () => window.removeEventListener("st:profile-updated", refreshProfile);
  }, []);
  useEffect(() => {
    const timer = setTimeout(() => {
      try {
        const saved = JSON.parse(
          localStorage.getItem("st-signature-frame") ?? "{}",
        );
        setTheme(saved.theme === "dark" ? "dark" : "light");
        setSidebarColour(saved.sidebarColour === "blue" ? "blue" : "white");
      } catch {
        /* Keep the default frame when browser storage is unavailable. */
      } finally {
        setFrameReady(true);
      }
    }, 0);
    return () => clearTimeout(timer);
  }, []);
  useEffect(() => {
    const keydown = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setPalette(true);
      }
      if (event.key === "Escape") {
        if (paletteRef.current) {
          event.preventDefault();
          setPalette(false);
        }
      }
    };
    window.addEventListener("keydown", keydown);
    return () => window.removeEventListener("keydown", keydown);
  }, []);
  const accountKey = account ? JSON.stringify([account.id, account.roles, account.moduleAccess]) : "";
  useEffect(() => {
    if (!accountKey) return;
    const controller = new AbortController();
    fetch(`${admin ? "/api/admin/accounts" : "/api/accounts"}?size=20&sort=name,asc`, { signal: controller.signal, cache: "no-store" }).then(async (response) => { if (!response.ok) throw Error("Accounts unavailable"); return (await response.json()).content as DataRow[]; })
      .then((rows) => { if (!controller.signal.aborted) setTenants(rows.map((row) => ({ id: String(row.id), name: textOf(row.name) }))); })
      .catch(() => { if (!controller.signal.aborted) setTenants([]); });
    return () => controller.abort();
  }, [accountKey, admin]);
  // Selected accounts outside the first page still need names, never raw ids (as TenantPicker does).
  const missingTenantKey = useMemo(
    () => (scope ?? []).filter((id) => !tenants.some((tenant) => tenant.id === id)).slice(0, 50).join(","),
    [scope, tenants],
  );
  useEffect(() => {
    if (!accountKey || !missingTenantKey) return;
    let active = true;
    const endpoint = admin ? "/api/admin/accounts" : "/api/accounts";
    const lookups = missingTenantKey.split(",").map((id) => {
      const cacheKey = `${accountKey}|${endpoint}|${id}`;
      let lookup = tenantNames.get(cacheKey);
      if (!lookup) {
        lookup = fetch(`${endpoint}/${encodeURIComponent(id)}`, { cache: "no-store" })
          .then(async (response) => {
            if (!response.ok) throw Error("Account unavailable");
            const row = await response.json();
            return { id: String(row.id ?? id), name: textOf(row.name) };
          })
          .catch(() => {
            tenantNames.delete(cacheKey);
            return null;
          });
        tenantNames.set(cacheKey, lookup);
      }
      return lookup;
    });
    void Promise.all(lookups).then((rows) => {
      if (!active) return;
      const found = rows.filter((row): row is Tenant => Boolean(row));
      if (!found.length) return;
      setExtraTenants((current) => {
        const merged = new Map(current.map((tenant) => [tenant.id, tenant]));
        let changed = false;
        for (const tenant of found)
          if (merged.get(tenant.id)?.name !== tenant.name) {
            merged.set(tenant.id, tenant);
            changed = true;
          }
        return changed ? [...merged.values()] : current;
      });
    });
    return () => {
      active = false;
    };
  }, [accountKey, admin, missingTenantKey]);
  const contextTenants = useMemo(() => {
    const extras = extraTenants.filter((extra) => !tenants.some((tenant) => tenant.id === extra.id));
    return extras.length ? [...tenants, ...extras] : tenants;
  }, [tenants, extraTenants]);
  useEffect(() => {
    if (
      !palette ||
      query.trim().length < 2 ||
      admin ||
      !canReadModule(account, "control")
    )
      return;
    const term = query.trim();
    const controller = new AbortController(),
      timer = setTimeout(() => {
        setSearchError("");
        setSearching(true);
        fetch(`/api/devices?search=${encodeURIComponent(term)}&size=8`, {
          signal: controller.signal,
          cache: "no-store",
        })
          .then(async (response) => {
            if (!response.ok)
              throw Error("Vehicle search is temporarily unavailable.");
            return response.json();
          })
          // The server already matches name, plate and IMEI across the whole fleet.
          .then((data) => setSearchRows(rowsFrom(data).slice(0, 6)))
          .catch((cause) => {
            if (cause.name !== "AbortError") setSearchError(cause.message);
          })
          .finally(() => { if (!controller.signal.aborted) setSearching(false); });
      }, 200);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [query, palette, admin, account]);
  const pageTerm = query.trim().toLowerCase();
  // Computed here (not from `root` further down) so opening search never reads it before initialisation.
  const rootSearch = admin || !!account?.roles.includes("SUPER_ADMIN");
  const matchingPages = !palette || !account ? [] : [...pages, ...additionalPages]
    .filter((item) => (!item.admin || rootSearch) && canOpenPage(account, item) && item.title.toLowerCase().includes(pageTerm))
    .slice(0, query.trim().length >= 2 ? 6 : 10);
  function rememberFrame(nextTheme = theme, nextSidebar = sidebarColour) {
    try {
      localStorage.setItem(
        "st-signature-frame",
        JSON.stringify({ theme: nextTheme, sidebarColour: nextSidebar }),
      );
    } catch {
      /* The workspace still works without persisted display preferences. */
    }
  }
  function switchTheme() {
    const next = theme === "dark" ? "light" : "dark";
    setTheme(next);
    rememberFrame(next);
  }
  function closeLayers() {
    document
      .querySelectorAll<HTMLDetailsElement>(".st-profile[open]")
      .forEach((element) => (element.open = false));
    setPalette(false);
    setQuery("");
    setSearchRows([]);
  }
  // Phones: pages without a tab of their own show a way back; opened directly, it leads to the full menu.
  const visited = useRef({ path: pathname, steps: 0 });
  useEffect(() => {
    if (visited.current.path !== pathname) visited.current = { path: pathname, steps: visited.current.steps + 1 };
  }, [pathname]);
  function goBack() {
    if (visited.current.steps > 0) router.back();
    else router.push("/app/more");
  }
  const logout = useCallback(async () => {
    // The logout route always clears the session cookies, even when the server cannot confirm the token
    // revocation in time (503). Only a failed request (no response) leaves the session in place.
    if (admin) await fetch("/api/admin/logout", { method: "POST", signal: AbortSignal.timeout(8000) }).catch(() => null);
    const response = await fetch("/api/auth/logout", {
      method: "POST",
      signal: AbortSignal.timeout(8000),
    }).catch(() => null);
    if (!response || (!response.ok && response.status !== 503)) {
      setError("Sign out failed. Check your connection and retry.");
      return;
    }
    if (admin) useAdminAuthStore.getState().logout();
    clearScopedReads();
    clearSessionProfile();
    // A full navigation drops every in-memory workspace state at once.
    window.location.replace("/login");
  }, [admin]);
  const root = admin || account?.roles.includes("SUPER_ADMIN");
  const section = (id: string): RailItem => {
    const hub = hubs.find((item) => item.id === id)!;
    return { id: hub.id, title: hub.title, icon: hub.icon, hub };
  };
  const mainItems: RailItem[] = [
    { id: "dashboard", title: "Dashboard", icon: "dashboard", href: "/app/dashboard" },
    { id: "live", title: "Live map", icon: "map", href: "/app/map" },
    section("control"),
    { id: "history", title: "History", icon: "history", href: "/app/history" },
    ...hubs.filter((item) => !["control", "admin"].includes(item.id)).map((item) => section(item.id)),
    { id: "settings", title: "Settings", icon: "settings", href: "/app/settings" },
    { id: "support", title: "Support", icon: "help", href: "/app/support" },
    ...(root ? [section("admin")] : []),
  ].filter(
    (item) =>
      ["dashboard", "support"].includes(item.id) ||
      canReadModule(account, item.id === "live" ? "control" : item.id),
  );
  const activeId = page?.hub ?? page?.id;
  const workspaceValue = useMemo(
    () => ({
      account: account ?? anonymousAccount,
      admin,
      tenants: contextTenants,
      scope,
      setScope,
      theme,
      sidebarColour,
      setSidebarColour: (value: "blue" | "white") => {
        setSidebarColour(value);
        rememberFrame(theme, value);
      },
      setTheme: (value: "light" | "dark") => {
        setTheme(value);
        rememberFrame(value);
      },
      openSearch: () => setPalette(true),
      signOut: () => void logout(),
    }),
    // rememberFrame only reads theme/sidebarColour, all listed here.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [account, admin, contextTenants, scope, theme, sidebarColour, logout],
  );
  const legacy =
    !["/app/dashboard", "/app/support", "/app/control"].includes(pathname) &&
    !pathname.startsWith("/app/control/") &&
    !pathname.startsWith("/app/fuel/") &&
    !pathname.startsWith("/app/video/") &&
    !pathname.startsWith("/app/maintenance/") &&
    !pathname.startsWith("/admin/system/settings");
  return (
    <div
      data-frame-ready={frameReady ? "true" : undefined}
      className={`st-workspace${admin ? " st-admin-mode" : ""}${map ? " st-map-page" : ""}`}
      data-theme={theme}
      data-sidebar-colour={sidebarColour}
    >
      <WorkspaceContext.Provider value={workspaceValue}>
        <header className="st-topbar">
          {account && !isTabPage(account, pathname) && (
            <button type="button" className="st-icon-button st-back" aria-label="Back" onClick={goBack}>
              <FiChevronLeft />
            </button>
          )}
          <TopbarTitle page={page} path={pathname} />
          <button
            className="st-command-button"
            onClick={() => setPalette(true)}
            aria-label="Search pages and vehicles"
          >
            <FiSearch />
            <span>Search vehicles, pages, IMEI…</span>
            <kbd>Ctrl K</kbd>
          </button>
          <div className="st-top-actions">
            <button
              type="button"
              className="st-theme-switch"
              role="switch"
              aria-label="Dark mode"
              aria-checked={theme === "dark"}
              disabled={!frameReady}
              title={`Switch to ${theme === "dark" ? "light" : "dark"} mode`}
              onClick={switchTheme}
            >
              <span className="st-theme-thumb" aria-hidden="true">{theme === "dark" ? <FiMoon /> : <FiSun />}</span>
            </button>
            {!admin && canReadModule(account, "control") && (
              <button
                className="st-button st-ai-trigger"
                onClick={() => setAssistantOpen(true)}
                aria-label="Open AI Assistant"
              >
                <LuSparkles />
                <span>AI Assistant</span>
              </button>
            )}
            {account &&
              (!admin ? (
                canReadModule(account, "control") ? (
                  <AlertWatcher onUnread={setUnread} />
                ) : null
              ) : (
                <Link
                  href="/admin/alerts"
                  className="st-icon-button"
                  aria-label="Alerts"
                >
                  <Icon name="bell" />
                </Link>
              ))}
            <Link
              href="/app/support"
              className="st-icon-button st-help"
              aria-label="Support"
            >
              <FiHelpCircle />
            </Link>
            <span className="st-top-divider" aria-hidden="true" />
            <details
              className="st-profile"
              onKeyDown={(event) => {
                if (event.key === "Escape") {
                  event.stopPropagation();
                  event.currentTarget.open = false;
                  event.currentTarget
                    .querySelector<HTMLElement>("summary")
                    ?.focus();
                }
              }}
            >
              <summary aria-label="Account menu">
                <span className="st-avatar">
                  {account?.displayName
                    .split(/\s+/)
                    .slice(0, 2)
                    .map((part) => part[0])
                    .join("")
                    .toUpperCase() || <FiUser />}
                </span>
              </summary>
              <div className="st-popover">
                <div className="st-profile-card">
                  <strong>{account?.displayName ?? "Account"}</strong>
                  <small>
                    {account?.demo ? "Demo" : primaryRoleLabel(account?.roles)}
                  </small>
                </div>
                <Link href="/app/profile" onClick={closeLayers}>
                  <FiUser />
                  Profile
                </Link>
                <Link
                  href={admin ? "/admin/system/settings" : "/app/settings"}
                  onClick={closeLayers}
                >
                  <Icon name="settings" />
                  Preferences
                </Link>
                {admin && (
                  <>
                    <Link href="/admin/devices" onClick={closeLayers}>
                      Device management
                    </Link>
                    <Link href="/admin/vehicles" onClick={closeLayers}>
                      Vehicle management
                    </Link>
                    <Link href="/admin/crm" onClick={closeLayers}>
                      CRM
                    </Link>
                    <Link href="/admin/support" onClick={closeLayers}>
                      Support tickets
                    </Link>
                  </>
                )}
                <button type="button" className="st-profile-theme" disabled={!frameReady} onClick={switchTheme}>
                  {theme === "dark" ? <FiSun /> : <FiMoon />}
                  {theme === "dark" ? "Light mode" : "Dark mode"}
                </button>
                <button onClick={() => void logout()}>
                  <FiLogOut />
                  Sign out
                </button>
              </div>
            </details>
          </div>
        </header>
        <NavRail
          items={mainItems}
          activeId={activeId}
          page={page}
          account={account}
          home={admin ? "/admin/overview" : "/app/dashboard"}
          onNavigate={closeLayers}
          onSignOut={() => void logout()}
        />
        <main className="st-main" id="workspace-main">
          {admin && impersonating && (
            <div className="st-impersonation">
              Viewing {impersonating.orgName}
              <button
                className="st-button st-small"
                onClick={() => {
                  stopImpersonation();
                  router.push("/admin/organisations");
                }}
              >
                Exit impersonation
              </button>
            </div>
          )}
          {error || (!account && sessionError) ? (
            <div className="st-state" role="alert">
              <Icon name="alert" size={28} />
              <h1>Workspace unavailable</h1>
              <p>{error || sessionError}</p>
              <button
                className="st-button st-primary"
                onClick={() => {
                  setError("");
                  setSessionError("");
                  setRevision((value) => value + 1);
                }}
              >
                Retry
              </button>
            </div>
          ) : !account ? (
            <div className="st-state" role="status">
              Checking your session…
            </div>
          ) : page && !canOpenPage(account, page) ? (
            <div className="st-state">
              <Icon name="shield" size={28} />
              <h1>Access unavailable</h1>
              <p>This module is not enabled for your account or role.</p>
              <Link className="st-button" href="/app/dashboard">
                Dashboard
              </Link>
              <Link className="st-link" href="/app/support">
                Contact support
              </Link>
            </div>
          ) : (
            <div
              className={`${fullFrame ? "st-map-content" : "st-page-content"}${legacy ? " st-legacy" : ""}`}
            >
              {admin &&
                page &&
                [
                  "/admin/system/audit-log",
                  "/admin/system/health",
                  "/admin/devices",
                  "/admin/vehicles",
                  "/admin/support",
                ].includes(pathname) && (
                  <PageHeader page={page} tenant={false} />
                )}
              {children}
            </div>
          )}
        </main>
        <AppTabBar account={account} pathname={pathname} unread={unread} />
        {account && !admin && canReadModule(account, "control") && (
          <FleetAiAssistant open={assistantOpen} onOpenChange={setAssistantOpen} />
        )}
        {palette && (
          <div
            className="st-dialog-backdrop"
            onClick={(event) => {
              if (event.target === event.currentTarget) setPalette(false);
            }}
          >
            <section
              className="st-command-dialog"
              role="dialog"
              aria-modal="true"
              aria-label="Search"
              ref={paletteRef}
              onKeyDown={(event) => {
                if (event.key === "Escape") {
                  event.stopPropagation();
                  setPalette(false);
                }
                if (event.key === "Tab") {
                  const nodes = [
                    ...event.currentTarget.querySelectorAll<HTMLElement>(
                      "input,a,button",
                    ),
                  ];
                  const first = nodes[0],
                    last = nodes[nodes.length - 1];
                  if (event.shiftKey && document.activeElement === first) {
                    event.preventDefault();
                    last.focus();
                  } else if (
                    !event.shiftKey &&
                    document.activeElement === last
                  ) {
                    event.preventDefault();
                    first.focus();
                  }
                }
              }}
            >
              <label className="st-command-input">
                <FiSearch />
                <input
                  autoFocus
                  placeholder="Search pages, vehicles or IMEI"
                  value={query}
                  onChange={(event) => {
                    setQuery(event.target.value);
                    setSearchRows([]);
                  }}
                  onKeyDown={(event) => {
                    const first = resultsRef.current?.querySelector<HTMLElement>("a");
                    if (event.key === "ArrowDown" && first) { event.preventDefault(); first.focus(); }
                    if (event.key === "Enter" && first) { event.preventDefault(); first.click(); }
                  }}
                />
                <button
                  className="st-icon-button"
                  aria-label="Close search"
                  onClick={() => setPalette(false)}
                >
                  <FiX />
                </button>
              </label>
              <div
                className="st-command-results"
                ref={resultsRef}
                onKeyDown={(event) => {
                  if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return;
                  const links = [...event.currentTarget.querySelectorAll<HTMLElement>("a")];
                  const index = links.indexOf(document.activeElement as HTMLElement);
                  event.preventDefault();
                  if (event.key === "ArrowUp" && index <= 0) { paletteRef.current?.querySelector<HTMLInputElement>("input")?.focus(); return; }
                  links[Math.min(links.length - 1, Math.max(0, index + (event.key === "ArrowDown" ? 1 : -1)))]?.focus();
                }}
              >
                {query.trim().length >= 2 && !admin && canReadModule(account, "control") && (
                  <>
                    <h3 className="st-command-heading">Vehicles</h3>
                    {searchRows.map((row) => (
                      <Link
                        key={String(row.id)}
                        href={`/app/map?vehicle=${encodeURIComponent(String(row.id))}`}
                        onClick={closeLayers}
                      >
                        <Icon name="truck" />
                        <span>{vehicleName(row)}</span>
                        <small>{textOf(row.imei, "")}</small>
                      </Link>
                    ))}
                    {!searchRows.length && !searchError && <p role="status" className="st-muted st-command-empty">{searching ? "Searching…" : "No vehicles match."}</p>}
                  </>
                )}
                {matchingPages.length > 0 && <h3 className="st-command-heading">Pages</h3>}
                {matchingPages.map((item) => (
                    <Link href={item.href} key={item.id} onClick={closeLayers}>
                      <Icon name={item.icon} />
                      <span>{item.title}</span>
                      <small>
                        {hubs.find((h) => h.id === item.hub)?.title}
                      </small>
                    </Link>
                  ))}
                {searchError && (
                  <p role="status" className="st-muted">
                    {searchError}
                  </p>
                )}
              </div>
            </section>
          </div>
        )}
      </WorkspaceContext.Provider>
    </div>
  );
}
