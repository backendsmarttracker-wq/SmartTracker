import { NextResponse } from "next/server";
import { backendUrl } from "@/lib/userBackend";
export async function GET(_request: Request, { params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  if (!/^[A-Za-z0-9_-]{43}$/.test(token)) return NextResponse.json({ message: "Link expired or unavailable" }, { status: 404 });
  try {
    const response = await fetch(`${backendUrl()}/api/v1/public/location-shares/${token}`, { cache: "no-store" });
    return NextResponse.json(await response.json().catch(() => null), { status: response.status, headers: { "Cache-Control": "no-store", "Referrer-Policy": "no-referrer", ...(response.headers.has("Retry-After") ? { "Retry-After": response.headers.get("Retry-After")! } : {}) } });
  } catch { return NextResponse.json({ message: "Location temporarily unavailable" }, { status: 503 }); }
}
