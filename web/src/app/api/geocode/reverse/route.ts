import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

/** Server-side reverse geocoding: the backend rounds, caches and rate-limits provider calls. */
export async function GET(request: Request) {
  const url = new URL(request.url);
  const lat = Number(url.searchParams.get("lat")), lon = Number(url.searchParams.get("lon"));
  if (!url.searchParams.get("lat") || !url.searchParams.get("lon") || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
    return NextResponse.json({ message: "Valid lat and lon are required" }, { status: 400 });
  }
  const response = await proxyUser(`/api/v1/geocode/reverse?lat=${lat.toFixed(4)}&lon=${lon.toFixed(4)}`);
  if (response.ok && response.status !== 204) response.headers.set("Cache-Control", "private, max-age=86400");
  return response;
}
