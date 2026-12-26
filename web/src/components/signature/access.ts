import type { WorkspaceAccount } from "./WorkspaceContext";
import type { PageDefinition } from "./navigation";
export function pageModule(page: PageDefinition) {
  if (page.admin || ["dashboard", "support", "settings", "profile", "managed-accounts", "more"].includes(page.id)) return null;
  if (page.id.startsWith("tenant-licence")) return null;
  if (page.hub) return page.hub;
  if (page.id === "live") return "control";
  if (
    page.id === "history" ||
    page.href.startsWith("/app/history") ||
    page.href.startsWith("/app/trips")
  )
    return "history";
  if (
    page.href.startsWith("/app/settings") ||
    page.href.startsWith("/app/branding")
  )
    return "settings";
  if (page.href.includes("/drivers/performance")) return "video";
  if (
    ["documents", "expenses", "vendors", "consigners", "tyres", "elock"].some(
      (name) => page.href.startsWith(`/app/${name}`),
    )
  )
    return "maintenance";
  return "control";
}
export function canReadModule(
  account: WorkspaceAccount | null,
  module: string,
) {
  return (
    account?.roles.includes("SUPER_ADMIN") ||
    !account?.moduleAccess ||
    ["READ", "WRITE"].includes(account.moduleAccess[module])
  );
}
export function canOpenPage(
  account: WorkspaceAccount | null,
  page: PageDefinition,
) {
  if (page.admin) return Boolean(account?.roles.includes("SUPER_ADMIN"));
  const area = pageModule(page);
  return area === null || canReadModule(account, area);
}

export function canReadFleetInsights(account: WorkspaceAccount | null) {
  return Boolean(account?.roles.some((role) => ["SUPER_ADMIN", "ADMIN", "TENANT_ADMIN", "FLEET_MANAGER"].includes(role)))
    && canReadModule(account, "control");
}

/** Mirrors the server's DEVICE_MANAGE writer rule; the backend remains the authority. */
export function canManageDevices(account: WorkspaceAccount | null) {
  if (!account) return false;
  if (account.roles.includes("SUPER_ADMIN")) return true;
  const writer = account.roles.some((role) => ["PLATFORM_ADMIN", "ADMIN", "TENANT_ADMIN", "FLEET_MANAGER"].includes(role));
  return writer && (!account.moduleAccess || account.moduleAccess.control === "WRITE");
}
