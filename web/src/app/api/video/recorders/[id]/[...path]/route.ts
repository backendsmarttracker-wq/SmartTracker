import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
import { videoRecorderOperation } from "@/lib/videoRoutePolicy";

async function proxy(request: Request, context: { params: Promise<{ id: string; path: string[] }> }) {
  const { id, path } = await context.params;
  if (!/^[0-9a-f-]{36}$/i.test(id) || !videoRecorderOperation(request.method, path)) return NextResponse.json({ message: "Unknown recorder operation" }, { status: 404 });
  let body: Uint8Array | undefined;
  if (["POST", "PUT"].includes(request.method)) {
    const chunks: Uint8Array[] = []; let size = 0; const reader = request.body?.getReader();
    if (reader) while (true) { const { done, value } = await reader.read(); if (done) break; size += value.byteLength; if (size > 65536) { await reader.cancel(); return NextResponse.json({ message: "Recorder request too large" }, { status: 413 }); } chunks.push(value); }
    body = new Uint8Array(size); let offset = 0; for (const chunk of chunks) { body.set(chunk, offset); offset += chunk.byteLength; }
  }
  const query = new URL(request.url).searchParams;
  if ([...query.keys()].some(key => !["limit", "offset"].includes(key)) || [...query.values()].some(value => !/^\d{1,7}$/.test(value))) return NextResponse.json({ message: "Invalid recorder query" }, { status: 400 });
  try {
    const response = await userFetch(`/api/v1/video/recorders/${encodeURIComponent(id)}/${path.map(encodeURIComponent).join("/")}${query.size ? "?" + query.toString() : ""}`, { method: request.method, headers: { "content-type": "application/json" }, body: body?.buffer as ArrayBuffer | undefined, redirect: "manual" });
    return new NextResponse(response.status === 204 ? null : response.body, { status: response.status, headers: { "content-type": response.headers.get("content-type") ?? "application/json", "cache-control": "private, no-store" } });
  } catch (cause) {
    const unauthenticated = cause instanceof Error && cause.message === "UNAUTHENTICATED";
    return NextResponse.json({ message: unauthenticated ? "Sign in to manage recorders" : "Recorder service unavailable" }, { status: unauthenticated ? 401 : 503 });
  }
}
export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
