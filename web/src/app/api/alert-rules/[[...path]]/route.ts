import { proxyUser } from "@/lib/userBackend";

type Context = { params: Promise<{ path?: string[] }> };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Allowed shapes: /, /types, /{id}, /{id}/enabled, each with its own methods. */
function allowed(path: string[], method: string) {
  if (path.length === 0) return method === "GET" || method === "POST";
  if (path.length === 1 && path[0] === "types") return method === "GET";
  if (path.length === 1 && UUID.test(path[0])) return method === "PUT" || method === "DELETE";
  if (path.length === 2 && UUID.test(path[0]) && path[1] === "enabled") return method === "PATCH";
  return false;
}

async function proxy(request: Request, context: Context) {
  const { path = [] } = await context.params;
  if (!allowed(path, request.method)) return Response.json({ message: "Alert rule route not found." }, { status: 404 });
  const source = new URL(request.url).searchParams, query = new URLSearchParams();
  const organisationId = source.get("organisationId");
  if (organisationId && UUID.test(organisationId)) query.set("organisationId", organisationId);
  const type = source.get("type");
  if (type && /^[A-Z_]{2,64}$/.test(type)) query.set("type", type);
  const target = `/api/v1/alert-rules${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}${query.size ? `?${query}` : ""}`;
  const init: RequestInit = { method: request.method };
  if (["POST", "PUT", "PATCH"].includes(request.method)) {
    const body = await request.json().catch(() => null);
    if (!body || typeof body !== "object" || Array.isArray(body)) return Response.json({ message: "A valid alert rule is required." }, { status: 400 });
    init.body = JSON.stringify(body);
  }
  return proxyUser(target, init, request.method === "POST" ? 201 : 200);
}

export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
export const PATCH = proxy;
export const DELETE = proxy;
