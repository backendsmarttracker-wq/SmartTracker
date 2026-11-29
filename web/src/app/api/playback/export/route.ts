import { NextResponse } from "next/server";
import { userFetch } from "@/lib/userBackend";

const FORMATS = new Set(["csv", "trips-csv", "gpx", "kml", "pdf"]);

/** Full-resolution route download (CSV, trips CSV, GPX, KML, PDF trip report); access is checked by the backend. */
export async function GET(request: Request) {
  const { searchParams } = new URL(request.url);
  const deviceId = searchParams.get("deviceId");
  const from = searchParams.get("from");
  const to = searchParams.get("to");
  const format = searchParams.get("format") ?? "csv";
  if (!deviceId || !from || !to || !FORMATS.has(format)) return NextResponse.json({ message: "Choose a vehicle, period and format" }, { status: 400 });
  const query = new URLSearchParams({ deviceId, from, to, format, timezone: searchParams.get("timezone") || "UTC" });
  searchParams.getAll("organisationId").forEach((id) => query.append("organisationId", id));
  try {
    const response = await userFetch(`/api/v1/playback/export?${query}`);
    if (!response.ok) {
      const body = await response.json().catch(() => null);
      return NextResponse.json({ message: body?.message || "Export unavailable" }, { status: response.status });
    }
    return new Response(response.body, { status: 200, headers: { "Content-Type": response.headers.get("Content-Type") || "application/octet-stream", "Content-Disposition": response.headers.get("Content-Disposition") || "attachment", "Cache-Control": "private, no-store" } });
  } catch (cause) {
    if (cause instanceof Error && cause.message === "UNAUTHENTICATED") return NextResponse.json({ message: "Unauthorized" }, { status: 401 });
    return NextResponse.json({ message: "Export unavailable" }, { status: 503 });
  }
}
