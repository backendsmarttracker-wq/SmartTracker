import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";

export async function GET(_request: Request, context: { params: Promise<{ id: string }> }) {
  const { id } = await context.params;
  try {
    const download = new URL(_request.url).searchParams.get("download") === "true";
    const response = await userFetch(`/api/v1/video/media/${encodeURIComponent(id)}/link${download ? "?download=true" : ""}`);
    const body = await response.json().catch(() => null);
    if (!response.ok) return NextResponse.json(body ?? { message: "Evidence is unavailable" }, { status: response.status });
    const destination = new URL(body.url), endpoint = new URL(process.env.VIDEO_STORAGE_ENDPOINT ?? "");
    if (destination.protocol !== "https:" || destination.origin !== endpoint.origin || !destination.hostname.endsWith(".r2.cloudflarestorage.com")) return NextResponse.json({ message: "Invalid evidence destination" }, { status: 502 });
    return new NextResponse(null, { status: 302, headers: { location: destination.toString(), "cache-control": "private, no-store", "referrer-policy": "no-referrer" } });
  } catch (cause) {
    const unauthenticated = cause instanceof Error && cause.message === "UNAUTHENTICATED";
    return NextResponse.json({ message: unauthenticated ? "Sign in to view evidence" : "Evidence service unavailable" }, { status: unauthenticated ? 401 : 503 });
  }
}
