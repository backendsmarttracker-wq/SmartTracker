import { NextResponse } from "next/server";
import { serverBackendUrl } from "@/lib/serverBackendUrl";

// Public: the backend only reports a demo user it has verified as an enabled VIEWER in a demo account.
export async function GET() {
  try {
    const upstream = await fetch(`${serverBackendUrl()}/api/v1/auth/demo-account`, {
      cache: "no-store",
      signal: AbortSignal.timeout(5000),
    });
    const data = upstream.ok ? await upstream.json().catch(() => null) : null;
    const available = Boolean(data?.available && typeof data.email === "string" && typeof data.password === "string");
    return NextResponse.json(
      available ? { available, email: data.email, password: data.password } : { available: false },
      { headers: { "cache-control": "no-store" } },
    );
  } catch {
    return NextResponse.json({ available: false }, { headers: { "cache-control": "no-store" } });
  }
}
