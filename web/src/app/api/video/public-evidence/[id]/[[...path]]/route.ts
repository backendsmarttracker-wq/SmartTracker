import { NextRequest, NextResponse } from "next/server";
import { backendUrl } from "@/lib/userBackend";
async function proxy(request: NextRequest, context: { params: Promise<{ id: string; path?: string[] }> }) {
  const { id, path = [] } = await context.params;
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id) || path.length > 1) return new NextResponse(null, { status: 404 });
  const access = request.method === "POST" && path[0] === "access";
  if (!access && (request.method !== "GET" || path.length && path[0] !== "file")) return new NextResponse(null, { status: 404 });
  const cookie = `st-evidence-${id}`; const token = access ? request.headers.get("X-Evidence-Token") : request.cookies.get(cookie)?.value;
  if (!token || !/^[A-Za-z0-9_-]{43}$/.test(token)) return new NextResponse(null, { status: 403 });
  const headers = new Headers({ "X-Evidence-Token": token }); const range = request.headers.get("range"); if (!access && range) headers.set("range", range);
  try {
    const upstream = await fetch(`${backendUrl()}/api/v1/public/video-evidence/${id}${!access && path[0] === "file" ? "/file" : ""}`, { headers, cache: "no-store", redirect: "error", signal: AbortSignal.timeout(30000) });
    const safe = new Headers({ "cache-control": "private, no-store", "referrer-policy": "no-referrer", "x-content-type-options": "nosniff" });
    if (access) {
      if (!upstream.ok) return new NextResponse(null, { status: upstream.status });
      const data = await upstream.json(); const seconds = Math.min(86400, Math.max(0, Math.floor((Date.parse(data.expiresAt) - Date.now()) / 1000)));
      if (!seconds) return new NextResponse(null, { status: 410 });
      const response = NextResponse.json({ expiresAt: data.expiresAt }, { headers: safe });
      response.cookies.set(cookie, token, { httpOnly: true, secure: process.env.NODE_ENV === "production", sameSite: "strict", path: `/api/video/public-evidence/${id}`, maxAge: seconds }); return response;
    }
    for (const name of ["content-type", "content-length", "content-range", "accept-ranges"]) { const value = upstream.headers.get(name); if (value) safe.set(name, value); }
    return new NextResponse(upstream.body, { status: upstream.status, headers: safe });
  } catch { return new NextResponse(null, { status: 503 }); }
}
export const GET = proxy;
export const POST = proxy;
