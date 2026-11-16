import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

const ACTIONS = new Set(["IMMOBILISE", "MOBILISE"]);
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Re-enter the current user's password to obtain a short-lived, single-use engine-control confirmation. */
export async function POST(request: Request) {
  const body = await request.json().catch(() => null) as { password?: unknown; deviceId?: unknown; action?: unknown } | null;
  if (typeof body?.password !== "string" || body.password.length === 0 || body.password.length > 256
    || typeof body.deviceId !== "string" || !UUID.test(body.deviceId)
    || typeof body.action !== "string" || !ACTIONS.has(body.action)) {
    return NextResponse.json({ message: "Password, vehicle and action are required" }, { status: 400 });
  }
  return proxyUser("/api/v1/auth/reauth", {
    method: "POST",
    body: JSON.stringify({ password: body.password, deviceId: body.deviceId, action: body.action }),
  });
}
