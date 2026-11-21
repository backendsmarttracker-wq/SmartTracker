import { NextResponse } from "next/server";
import { proxyUser, userFetch } from "@/lib/userBackend";
const OPERATIONS = new Set(["page", "summary", "export", "acknowledge-bulk"]);
type Context = { params: Promise<{ operation: string }> };
export async function GET(request: Request, { params }: Context) {
  const { operation } = await params;
  if (!OPERATIONS.has(operation) || operation === "acknowledge-bulk") return NextResponse.json({ message: "Not found" }, { status: 404 });
  const path = `/api/v1/telemetry/alerts/${operation}${new URL(request.url).search}`;
  if (operation !== "export") return proxyUser(path);
  try { const response = await userFetch(path); return new Response(response.body, { status: response.status, headers: { "Content-Type": response.headers.get("Content-Type") || "text/csv", "Content-Disposition": response.headers.get("Content-Disposition") || "attachment; filename=alerts.csv", "Cache-Control": "no-store" } }); }
  catch { return NextResponse.json({ message: "Export unavailable" }, { status: 503 }); }
}
export async function POST(request: Request, { params }: Context) {
  const { operation } = await params;
  if (operation !== "acknowledge-bulk") return NextResponse.json({ message: "Not found" }, { status: 404 });
  const body = await request.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/telemetry/alerts/acknowledge-bulk", { method: "POST", body: JSON.stringify(body) });
}
