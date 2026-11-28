import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

export async function POST(request: Request, context: { params: Promise<{ path?: string[] }> }) {
  const { path = [] } = await context.params;
  if (path.length && !(path.length === 2 && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(path[0]) && path[1] === "control")) return NextResponse.json({ message: "Unknown playback operation" }, { status: 404 });
  const reader = request.body?.getReader(); let body = "", size = 0;
  const decoder = new TextDecoder();
  if (reader) while (true) {
    const { done, value } = await reader.read(); if (done) break;
    size += value.byteLength;
    if (size > 4096) { await reader.cancel(); return NextResponse.json({ message: "Playback request too large" }, { status: 413 }); }
    body += decoder.decode(value, { stream: true });
  }
  body += decoder.decode();
  try { JSON.parse(body); } catch { return NextResponse.json({ message: "Invalid playback request" }, { status: 400 }); }
  const response = await proxyUser(`/api/v1/video/playback${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}`, { method: "POST", headers: { "content-type": "application/json" }, body });
  response.headers.set("cache-control", "private, no-store");
  return response;
}
