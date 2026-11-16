import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function POST(request: Request, context: { params: Promise<{ id: string }> }) {
  const { id } = await context.params;
  const body = await request.json().catch(() => null) as { action?: string } | null;
  if (body?.action !== "immobilise" && body?.action !== "mobilise") {
    return NextResponse.json({ message: "Action must be immobilise or mobilise" }, { status: 400 });
  }
  // The client generates one key per user action and reuses it across retries.
  const key = request.headers.get("Idempotency-Key");
  if (!key || !UUID.test(key)) {
    return NextResponse.json({ message: "A command request key is required" }, { status: 400 });
  }
  const confirmation = request.headers.get("X-Reauth-Token");
  if (!confirmation || confirmation.length > 512 || !/^[A-Za-z0-9._~-]+$/.test(confirmation)) {
    return NextResponse.json({ message: "Password confirmation required" }, { status: 403 });
  }
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/${body.action}`, {
    method: "POST", body: "{}", headers: { "Idempotency-Key": key, "X-Reauth-Token": confirmation },
  });
}
