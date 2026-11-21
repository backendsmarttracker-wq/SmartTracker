import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

// CSV vehicle import into the caller's account. The backend validates every row like a single add
// (IMEI, duplicates, capacity, device-management rights) and reports each rejection.
export async function POST(req: Request) {
  const body = await req.json().catch(() => null) as { rows?: unknown } | null;
  if (!body || !Array.isArray(body.rows) || body.rows.length === 0 || body.rows.length > 500) {
    return NextResponse.json({ message: "Send between 1 and 500 rows" }, { status: 400 });
  }
  const keys = ["imei", "name", "vehiclePlate", "deviceType", "simNumber", "mobileCarrier"];
  const rows = body.rows.map((row) => {
    const source = row && typeof row === "object" ? row as Record<string, unknown> : {};
    return Object.fromEntries(keys.map((key) => [key, typeof source[key] === "string" ? String(source[key]).slice(0, 120) : ""]));
  });
  return proxyUser("/api/v1/devices/import", { method: "POST", body: JSON.stringify({ rows }) });
}
