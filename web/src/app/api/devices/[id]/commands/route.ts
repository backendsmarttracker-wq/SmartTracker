import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

type Params = { params: Promise<{ id: string }> };

// GPRS device commands: presets, connection state and history (GET); send a preset or plain text (POST).
// The backend authorises DEVICE_MANAGE, refuses engine/server/APN/lock commands and records every send.
export async function GET(_: Request, { params }: Params) {
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/commands`);
}

export async function POST(req: Request, { params }: Params) {
  const body = await req.json().catch(() => null);
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return NextResponse.json({ message: "Invalid request" }, { status: 400 });
  }
  const { preset, text, intervalSeconds } = body as Record<string, unknown>;
  const { id } = await params;
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/commands`, {
    method: "POST",
    body: JSON.stringify({
      preset: typeof preset === "string" ? preset : undefined,
      text: typeof text === "string" ? text : undefined,
      intervalSeconds: typeof intervalSeconds === "number" ? intervalSeconds : undefined,
    }),
  });
}
