import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
async function proxy(request: Request, context: { params: Promise<{ path?: string[] }> }) {
  const { path = [] } = await context.params;
  const allowed = path.length === 1 && (path[0] === "cameras" && request.method === "GET" || path[0] === "preferences" && ["GET", "PUT"].includes(request.method))
    || path.length === 3 && path[0] === "cameras" && uuid.test(path[1]) && ["summary", "usage", "evidence", "events", "report"].includes(path[2]) && request.method === "GET"
    || path.length === 4 && path[0] === "cameras" && uuid.test(path[1]) && path[2] === "events" && path[3] === "handle" && request.method === "POST";
  if (!allowed) return NextResponse.json({ message: "Unknown video operation" }, { status: 404 });
  const query = new URL(request.url).searchParams;
  if (query.toString().length > 40000 || [...query.keys()].some(key => !["organisationId", "state", "search", "from", "to", "limit", "offset", "event", "priority"].includes(key))) return NextResponse.json({ message: "Invalid video query" }, { status: 400 });
  let body: Uint8Array | undefined;
  if (["POST", "PUT"].includes(request.method)) {
    const parts: Uint8Array[] = []; let size = 0; const reader = request.body?.getReader();
    if (reader) while (true) { const { done, value } = await reader.read(); if (done) break; size += value.byteLength; if (size > 65536) { await reader.cancel(); return NextResponse.json({ message: "Video request too large" }, { status: 413 }); } parts.push(value); }
    body = new Uint8Array(size); let offset = 0; for (const part of parts) { body.set(part, offset); offset += part.byteLength; }
  }
  try {
    const response = await userFetch(`/api/v1/video/${path.map(encodeURIComponent).join("/")}${query.size ? "?" + query : ""}`, { method: request.method, headers: { "content-type": "application/json" }, body: body?.buffer as ArrayBuffer | undefined, redirect: "manual" });
    if (response.status >= 300 && response.status < 400) return NextResponse.json({ message: "Unexpected video response" }, { status: 502 });
    return new NextResponse(response.status === 204 ? null : response.body, { status: response.status, headers: { "content-type": "application/json", "cache-control": "private, no-store", "x-content-type-options": "nosniff" } });
  } catch (cause) { const denied = cause instanceof Error && cause.message === "UNAUTHENTICATED"; return NextResponse.json({ message: denied ? "Sign in to view video" : "Video service unavailable" }, { status: denied ? 401 : 503 }); }
}
export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
