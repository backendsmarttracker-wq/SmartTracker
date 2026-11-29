import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

type Params = { params: Promise<{ id: string }> };

// Tracker replacement is authorised by the backend (DEVICE_MANAGE within the caller's account scope).
export async function POST(req: Request, { params }: Params) {
  const body = await req.json().catch(() => null);
  if (!body || typeof body !== "object" || Array.isArray(body)) return NextResponse.json({ message: "Invalid request" }, { status: 400 });
  const { id } = await params;
  const { imei, model, protocol } = body as Record<string, unknown>;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/replace-tracker`, {
    method: "POST",
    body: JSON.stringify({ imei: typeof imei === "string" ? imei : "", model: typeof model === "string" ? model : null, protocol: typeof protocol === "string" ? protocol : null }),
  });
}
