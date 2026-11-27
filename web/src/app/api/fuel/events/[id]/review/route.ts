import { proxyUser } from "@/lib/userBackend";
export async function PUT(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params, body = await request.json().catch(() => null);
  if (!body || typeof body.reason !== "string") return Response.json({ message: "Review reason is required" }, { status: 400 });
  return proxyUser(`/api/v1/fuel/events/${encodeURIComponent(id)}/review`, { method: "PUT", body: JSON.stringify(body) });
}
