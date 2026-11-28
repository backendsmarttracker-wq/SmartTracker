import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";
import { videoLiveOperation, videoMediaQuery } from "@/lib/videoRoutePolicy";

async function proxy(request: Request, context: { params: Promise<{ path?: string[] }> }) {
  const { path = [] } = await context.params;
  if (!videoLiveOperation(request.method, path)) return NextResponse.json({ message: "Unknown video operation" }, { status: 404 });
  const media = path[1] === "hls" || path[1] === "whep";
  const query = media ? videoMediaQuery(new URL(request.url).searchParams) : "";
  if (query === null) return NextResponse.json({ message: "Invalid video link" }, { status: 400 });
  const headers = new Headers();
  let body: Uint8Array | undefined;
  if (["POST", "PATCH"].includes(request.method)) {
    const chunks: Uint8Array[] = []; let size = 0;
    const reader = request.body?.getReader();
    if (reader) while (true) {
      const { done, value } = await reader.read(); if (done) break;
      size += value.byteLength;
      if (size > 131072) { await reader.cancel(); return NextResponse.json({ message: "Video request too large" }, { status: 413 }); }
      chunks.push(value);
    }
    body = new Uint8Array(size); let offset = 0;
    for (const chunk of chunks) { body.set(chunk, offset); offset += chunk.byteLength; }
    headers.set("content-type", path[1] === "whep" ? request.method === "PATCH" ? "application/trickle-ice-sdpfrag" : "application/sdp" : "application/json");
    const match = request.headers.get("if-match"); if (match && match.length < 200) headers.set("if-match", match);
  }
  try {
    const response = await userFetch(`/api/v1/video/live${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}${query}`, {
      method: request.method, headers, body: body?.buffer as ArrayBuffer | undefined, redirect: "manual",
    });
    const outgoing = new Headers({ "cache-control": "private, no-store", "x-content-type-options": "nosniff", "referrer-policy": "no-referrer" });
    for (const key of ["content-type", "etag"]) { const value = response.headers.get(key); if (value) outgoing.set(key, value); }
    const location = response.headers.get("location");
    if (location) {
      if (!location.startsWith(`/api/video/live/${path[0]}/whep/`) || location.includes("\r") || location.includes("\n")) return NextResponse.json({ message: "Invalid video negotiation" }, { status: 502 });
      outgoing.set("location", location);
    }
    if ([301, 302, 303, 307, 308].includes(response.status)) return NextResponse.json({ message: "Unexpected media redirect" }, { status: 502 });
    return new NextResponse(response.status === 204 ? null : response.body, { status: response.status, headers: outgoing });
  } catch (cause) {
    const unauthenticated = cause instanceof Error && cause.message === "UNAUTHENTICATED";
    return NextResponse.json({ message: unauthenticated ? "Sign in to view video" : "Video service unavailable" }, { status: unauthenticated ? 401 : 503 });
  }
}
export const GET = proxy;
export const POST = proxy;
export const PATCH = proxy;
export const DELETE = proxy;
