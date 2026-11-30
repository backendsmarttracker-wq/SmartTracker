import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

type Params = { params: Promise<{ id: string }> };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

// Account links are authorised by the backend: reading needs device visibility, changing needs DEVICE_MANAGE on the owner.
export async function GET(_: Request, { params }: Params) {
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/account-links`);
}

export async function POST(req: Request, { params }: Params) {
  const body = await req.json().catch(() => null) as Record<string, unknown> | null;
  const organisationId = typeof body?.organisationId === "string" ? body.organisationId : "";
  const mode = body?.mode === "PRIMARY" || body?.mode === "SECONDARY" ? body.mode : "";
  if (!UUID.test(organisationId) || !mode) return NextResponse.json({ message: "Choose an account and a link type" }, { status: 400 });
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/account-links`, { method: "POST", body: JSON.stringify({ organisationId, mode }) });
}
