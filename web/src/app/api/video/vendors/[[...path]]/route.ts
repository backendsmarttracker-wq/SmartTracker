import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
async function proxy(request: Request, context: { params: Promise<{ path?: string[] }> }) {
  const { path = [] } = await context.params;
  const allowed = !path.length && ["GET", "POST"].includes(request.method) || path.length === 1 && uuid.test(path[0]) && ["GET", "PUT"].includes(request.method) || path.length === 2 && uuid.test(path[0]) && (path[1] === "devices" && ["GET", "PUT"].includes(request.method) || path[1] === "events" && request.method === "GET" || path[1] === "sync" && request.method === "POST");
  if (!allowed) return NextResponse.json({ message: "Unknown vendor operation" }, { status: 404 });
  const query = new URL(request.url).searchParams;
  if ([...query.keys()].some(key => key !== "organisationId") || query.has("organisationId") && !uuid.test(query.get("organisationId") || "")) return NextResponse.json({ message: "Invalid account" }, { status: 400 });
  let body: Uint8Array | undefined;
  if (["POST", "PUT"].includes(request.method)) { const reader = request.body?.getReader(), parts: Uint8Array[] = []; let size = 0; if (reader) while (true) { const { done, value } = await reader.read(); if (done) break; size += value.byteLength; if (size > 32768) { await reader.cancel(); return NextResponse.json({ message: "Vendor configuration too large" }, { status: 413 }); } parts.push(value); } body = new Uint8Array(size); let offset = 0; for (const part of parts) { body.set(part, offset); offset += part.byteLength; } }
  try { const response = await userFetch(`/api/v1/video/vendor-connections${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}${query.size ? "?" + query : ""}`, { method: request.method, headers: { "content-type": "application/json" }, body: body?.buffer as ArrayBuffer | undefined, redirect: "manual" }); if (response.status >= 300 && response.status < 400) return NextResponse.json({ message: "Unexpected vendor response" }, { status: 502 }); return new NextResponse(response.status === 204 ? null : response.body, { status: response.status, headers: { "content-type": "application/json", "cache-control": "private, no-store" } }); } catch (cause) { const denied = cause instanceof Error && cause.message === "UNAUTHENTICATED"; return NextResponse.json({ message: denied ? "Sign in to configure integrations" : "Vendor integrations unavailable" }, { status: denied ? 401 : 503 }); }
}
export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
