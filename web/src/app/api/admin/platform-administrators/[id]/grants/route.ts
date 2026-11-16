import { proxyAdmin } from "@/lib/adminBackend";
import { requireAdmin } from "@/lib/requireAdmin";
type Context = { params: Promise<{ id: string }> };
async function forward(request: Request, context: Context) {
  const denied = await requireAdmin(); if (denied) return denied;
  const { id } = await context.params;
  if (!/^[0-9a-f-]{36}$/i.test(id)) return Response.json({ message: "Administrator not found." }, { status: 404 });
  return proxyAdmin(request, `/api/v1/admin/platform-administrators/${id}/grants`, { method: request.method, ...(request.method === "PUT" ? { body: await request.text() } : {}) });
}
export const GET = forward, PUT = forward;
