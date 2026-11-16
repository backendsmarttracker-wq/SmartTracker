import { proxyAdmin } from "./adminBackend";
import { proxyUser } from "./userBackend";
import { requireAdmin } from "./requireAdmin";
export type AccountRouteContext = { params: Promise<{ path?: string[] }> };
export async function proxyAccounts(request: Request, context: AccountRouteContext, admin = false) {
  const { path = [] } = await context.params;
  const uuid = (id: string) => /^[0-9a-f-]{36}$/i.test(id);
  if (!(path.length === 0 || path.length === 1 && (path[0] === "access" || uuid(path[0])) || path.length === 2 && uuid(path[0]) && ["devices", "users"].includes(path[1]) || path.length === 3 && uuid(path[0]) && path[1] === "users" && uuid(path[2]))) return Response.json({ message: "Account route not found." }, { status: 404 });
  if (admin) { const denied = await requireAdmin(); if (denied) return denied; }
  const source = new URL(request.url).searchParams, query = new URLSearchParams();
  for (const key of ["page", "size", "sort", "search", "plan", "status"]) { const value = source.get(key); if (value !== null) query.set(key, value); }
  const target = `/api/v1/accounts${path.length ? "/" + path.join("/") : ""}?${query}`;
  const init: RequestInit = { method: request.method };
  if (["POST", "PUT", "PATCH"].includes(request.method)) {
    const body = await request.json().catch(() => null);
    if (!body) return Response.json({ message: "A valid account form is required." }, { status: 400 });
    init.body = JSON.stringify(body);
  }
  return admin ? proxyAdmin(request, target, init, request.method === "POST" ? 201 : 200) : proxyUser(target, init);
}
