import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

type Params = { params: Promise<{ id: string }> };

// Device management is authorised by the backend (DEVICE_MANAGE within the caller's account scope).
export async function GET(_: Request, { params }: Params) {
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}`);
}

export async function PUT(req: Request, { params }: Params) {
  const body = await req.json().catch(() => null);
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return NextResponse.json({ message: "Invalid request" }, { status: 400 });
  }
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}`, {
    method: "PUT",
    body: JSON.stringify(body),
  });
}

export async function DELETE(_: Request, { params }: Params) {
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}`, { method: "DELETE" });
}
