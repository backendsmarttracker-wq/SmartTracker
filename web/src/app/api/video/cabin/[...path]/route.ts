import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
async function proxy(request: Request, context: { params: Promise<{ path: string[] }> }) {
  const { path } = await context.params;
  const allowed = path.length === 1 && (path[0] === "policy" && ["GET", "PUT"].includes(request.method) || path[0] === "sessions" && request.method === "POST")
    || path.length === 2 && path[0] === "sessions" && uuid.test(path[1]) && ["GET", "DELETE"].includes(request.method)
    || path.length === 3 && path[0] === "sessions" && uuid.test(path[1]) && (path[2] === "audio" && request.method === "GET" || ["talk", "ticket"].includes(path[2]) && request.method === "POST");
  if (!allowed) return NextResponse.json({ message: "Unknown cabin audio operation" }, { status: 404 });
  const query = new URL(request.url).searchParams;
  if ([...query.keys()].some(key => key !== "deviceId") || query.has("deviceId") && !uuid.test(query.get("deviceId") || "")) return NextResponse.json({ message: "Invalid camera" }, { status: 400 });
  const binary = path[2] === "talk"; let body: Uint8Array | undefined;
  if (["POST", "PUT"].includes(request.method)) { const reader = request.body?.getReader(); const parts: Uint8Array[] = []; let size = 0; if (reader) while (true) { const { done, value } = await reader.read(); if (done) break; size += value.byteLength; if (size > (binary ? 1900 : 4096)) { await reader.cancel(); return NextResponse.json({ message: "Cabin audio request too large" }, { status: 413 }); } parts.push(value); } body = new Uint8Array(size); let offset = 0; for (const part of parts) { body.set(part, offset); offset += part.byteLength; } }
  try { const response = await userFetch(`/api/v1/video/cabin/${path.map(encodeURIComponent).join("/")}${query.size ? "?" + query : ""}`, { method: request.method, headers: { "content-type": binary ? "application/octet-stream" : "application/json" }, body: body?.buffer as ArrayBuffer | undefined, redirect: "manual" }); return new NextResponse(response.status === 204 ? null : response.body, { status: response.status, headers: { "content-type": response.headers.get("content-type") || "application/json", "cache-control": "private, no-store", "x-content-type-options": "nosniff" } }); } catch (cause) { const denied = cause instanceof Error && cause.message === "UNAUTHENTICATED"; return NextResponse.json({ message: denied ? "Sign in to manage cabin audio" : "Cabin audio unavailable" }, { status: denied ? 401 : 503 }); }
}
export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
export const DELETE = proxy;
