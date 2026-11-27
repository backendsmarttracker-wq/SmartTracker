import { proxyUser } from "@/lib/userBackend";
type Context = { params: Promise<{ id: string }> };
export async function GET(_request: Request, context: Context) {
  const { id } = await context.params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/gateway`);
}
export async function PUT(request: Request, context: Context) {
  const { id } = await context.params;
  const body = await request.json().catch(() => null);
  if (!body || typeof body.enabled !== "boolean") return Response.json({ message: "Choose an intake source" }, { status: 400 });
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/gateway`, { method: "PUT", body: JSON.stringify(body) });
}
