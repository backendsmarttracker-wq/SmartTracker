import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
type Context = { params: Promise<{ id: string }> };
export async function GET(_request: Request, { params }: Context) { const { id } = await params; return proxyUser(`/api/v1/places/${encodeURIComponent(id)}`); }
export async function PUT(request: Request, { params }: Context) {
  const { id } = await params; const body = await request.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser(`/api/v1/places/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) });
}
export async function DELETE(_request: Request, { params }: Context) { const { id } = await params; return proxyUser(`/api/v1/places/${encodeURIComponent(id)}`, { method: "DELETE" }); }
