import { proxyAdmin } from "./adminBackend";
import { proxyUser } from "./userBackend";
import { requireAdmin } from "./requireAdmin";
export type LicenceRouteContext = { params: Promise<{ path?: string[] }> };
export async function proxyLicences(request: Request, context: LicenceRouteContext, admin = false) {
  if (admin) { const denied = await requireAdmin(); if (denied) return denied; }
  const path = ((await context.params).path ?? []).join("/"), id = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
  const allowed = request.method === "GET" ? ["", "access", "catalogue", "consumption", "devices", "reconciliation", "policy"].includes(path) : path === "" || path === "policy" || new RegExp(`^${id}/(delegate|assign|renew|revoke)$`).test(path) || new RegExp(`^devices/${id}/release$`).test(path);
  if (!allowed) return Response.json({ message: "Unknown licence action." }, { status: 404 });
  const source = new URL(request.url).searchParams, query = new URLSearchParams();
  if (source.getAll("organisationId").length > 1) return Response.json({ message: "Select one account." }, { status: 400 });
  for (const key of ["organisationId", "page", "size", "search", "sort"]) { const value = source.get(key); if (value !== null) query.set(key, value); }
  const target = `/api/v1/licences${path ? "/" + path : ""}?${query}`;
  const init: RequestInit = { method: request.method, headers: request.method === "POST" ? { "Idempotency-Key": request.headers.get("Idempotency-Key") ?? "" } : {}, ...(request.method === "POST" ? { body: await request.text() } : {}) };
  const status = request.method === "POST" && (path === "" || path.endsWith("/delegate")) ? 201 : 200;
  return admin ? proxyAdmin(request, target, init, status) : proxyUser(target, init, status);
}
