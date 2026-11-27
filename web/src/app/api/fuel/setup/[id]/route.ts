import { proxyUser } from "@/lib/userBackend";
type Context = { params: Promise<{ id: string }> };
export async function GET(_request: Request, context: Context) {
  const { id } = await context.params;
  return proxyUser(`/api/v1/fuel/setup/${encodeURIComponent(id)}`);
}
export async function PUT(request: Request, context: Context) {
  const { id } = await context.params;
  const body = await request.json().catch(() => null);
  if (!body || typeof body !== "object") return Response.json({ message: "Invalid fuel setup" }, { status: 400 });
  return proxyUser(`/api/v1/fuel/setup/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) });
}
