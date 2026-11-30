export const ROLE_LABELS: Record<string, string> = {
  SUPER_ADMIN: "Root superadmin", PLATFORM_SUPER_ADMIN: "Platform superadmin", PLATFORM_ADMIN: "Platform admin",
  TENANT_ADMIN: "Account admin", ADMIN: "Admin", FLEET_MANAGER: "Fleet manager", VIEWER: "Viewer", DRIVER: "Driver", USER: "User",
};

const PRIORITY = ["SUPER_ADMIN", "PLATFORM_SUPER_ADMIN", "PLATFORM_ADMIN", "TENANT_ADMIN", "ADMIN", "FLEET_MANAGER", "VIEWER", "DRIVER", "USER"];

/** The label of the most senior role held. Root is shown only when the effective root role is not a delegated platform superadmin. */
export function primaryRoleLabel(roles: readonly string[] | undefined): string {
  const held = new Set(roles ?? []);
  if (held.has("PLATFORM_SUPER_ADMIN")) return ROLE_LABELS.PLATFORM_SUPER_ADMIN;
  const role = PRIORITY.find((candidate) => held.has(candidate)) ?? roles?.[0];
  return role ? ROLE_LABELS[role] ?? role.replaceAll("_", " ").toLowerCase() : "";
}
