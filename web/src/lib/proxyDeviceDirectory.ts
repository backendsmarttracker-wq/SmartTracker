import { proxyAdmin } from "./adminBackend";
import { proxyUser } from "./userBackend";
import { requireAdmin } from "./requireAdmin";
export type DirectoryContext = { params: Promise<{ module: string; path?: string[] }> };
export async function proxyDeviceDirectory(request: Request, context: DirectoryContext, admin = false) {
  const { module, path = [] } = await context.params;
  if (!["control", "history", "fuel", "video", "maintenance", "reports", "settings"].includes(module) || path.length > 1 || path.some((id) => !/^[0-9a-f-]{36}$/i.test(id))) return Response.json({ message: "Unknown device directory." }, { status: 404 });
  if (admin) { const denied = await requireAdmin(); if (denied) return denied; }
  const input = new URL(request.url).searchParams, params = new URLSearchParams();
  for (const key of ["after", "limit", "search", "kind"]) { const value = input.get(key); if (value !== null) params.set(key, value); }
  input.getAll("organisationId").forEach((id) => params.append("organisationId", id));
  const target = `/api/v1/directory/${module}/devices${path[0] ? "/" + path[0] : ""}?${params}`;
  return admin ? proxyAdmin(request, target) : proxyUser(target);
}
