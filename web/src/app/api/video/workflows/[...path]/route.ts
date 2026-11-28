import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
const id = "[0-9a-fA-F-]{36}";
async function proxy(request: Request, context: { params: Promise<{ path: string[] }> }) {
  const { path } = await context.params; const operation = path.join("/");
  const reads = new RegExp(`^(cameras/${id}/events/${id}/annotations|media/${id}/shares|casepacks/${id}/download|cameras/${id}/coaching(/subjects)?)$`);
  const writes = new RegExp(`^(cameras/${id}/events/${id}/(annotations|casepacks)|media/${id}/shares|shares/${id}/revoke|cameras/${id}/coaching(/${id}/complete)?)$`);
  if (!(request.method === "GET" ? reads : writes).test(operation)) return NextResponse.json({ message: "Unknown evidence operation" }, { status: 404 });
  const query = new URL(request.url).searchParams;
  if ([...query.keys()].some(key => !["from", "to", "limit", "offset"].includes(key))) return NextResponse.json({ message: "Invalid query" }, { status: 400 });
  let body: string | undefined;
  if (request.method === "POST") {
    const reader = request.body?.getReader(); let size = 0; const chunks: Uint8Array[] = [];
    if (reader) while (true) { const part = await reader.read(); if (part.done) break; size += part.value.byteLength; if (size > 16384) { await reader.cancel(); return NextResponse.json({ message: "Request too large" }, { status: 413 }); } chunks.push(part.value); }
    const bytes = new Uint8Array(size); let offset = 0; for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.byteLength; } body = size ? new TextDecoder().decode(bytes) : undefined;
  }
  try {
    const upstream = await userFetch(`/api/v1/video/workflows/${operation}${query.size ? "?" + query : ""}`, { method: request.method, body, redirect: "manual" });
    if (upstream.status >= 300 && upstream.status < 400) return NextResponse.json({ message: "Unexpected evidence response" }, { status: 502 });
    const headers = new Headers({ "cache-control": "private, no-store", "x-content-type-options": "nosniff" });
    for (const key of ["content-type", "content-length", "content-disposition"]) { const value = upstream.headers.get(key); if (value) headers.set(key, value); }
    return new NextResponse(upstream.status === 204 ? null : upstream.body, { status: upstream.status, headers });
  } catch (error) { return NextResponse.json({ message: "Evidence operation unavailable" }, { status: error instanceof Error && error.message === "UNAUTHENTICATED" ? 401 : 503 }); }
}
export const GET = proxy;
export const POST = proxy;
