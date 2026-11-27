import { NextResponse } from "next/server";
import { proxyAdmin, adminFetch } from "@/lib/adminBackend";
type Context = { params: Promise<{ operation: string }> };
export async function GET(request: Request, { params }: Context) {
  const { operation } = await params;
  if (!["page", "summary", "export"].includes(operation)) return NextResponse.json({ message: "Not found" }, { status: 404 });
  const path = `/api/v1/telemetry/alerts/${operation}${new URL(request.url).search}`;
  if (operation !== "export") return proxyAdmin(request, path);
  try { const response = await adminFetch(request, path); return new Response(response.body, { status: response.status, headers: { "Content-Type": response.headers.get("Content-Type") || "text/csv", "Content-Disposition": response.headers.get("Content-Disposition") || "attachment; filename=alerts.csv", "Cache-Control": "no-store" } }); }
  catch { return NextResponse.json({ message: "Export unavailable" }, { status: 503 }); }
}
export async function POST(request: Request, { params }: Context) {
  const { operation } = await params;
  if (operation !== "acknowledge-bulk" && operation !== "acknowledge-all") return NextResponse.json({ message: "Not found" }, { status: 404 });
  const body = await request.json().catch(() => null); if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyAdmin(request, `/api/v1/telemetry/alerts/${operation}`, { method: "POST", body: JSON.stringify(body) });
}
