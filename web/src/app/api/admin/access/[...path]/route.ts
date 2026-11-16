import { proxyAdmin } from "@/lib/adminBackend";
type Context = { params: Promise<{ path: string[] }> };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** Only the backend's existing access operations: PUT users/{id}/profile and POST reset. */
function allowed(method: string, path: string[]) {
  if (method === "PUT") return path.length === 3 && path[0] === "users" && UUID.test(path[1]) && path[2] === "profile";
  if (method === "POST") return path.length === 1 && path[0] === "reset";
  return false;
}
async function forward(request: Request, context: Context) {
  const { path } = await context.params;
  if (!allowed(request.method, path))
    return Response.json({ message: "Unknown access route" }, { status: 404 });
  return proxyAdmin(
    request,
    `/api/v1/admin/access/${path.map(encodeURIComponent).join("/")}`,
    { method: request.method, body: await request.text() },
  );
}
export const POST = forward,
  PUT = forward;
