import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

/** Alerts raised during a replayed period, for route markers. */
export async function GET(request: Request) {
  const { searchParams } = new URL(request.url);
  const deviceId = searchParams.get("deviceId");
  const from = searchParams.get("from");
  const to = searchParams.get("to");
  if (!deviceId || !from || !to) return NextResponse.json({ message: "Device and date range are required" }, { status: 400 });
  const query = new URLSearchParams({ deviceId, from, to });
  searchParams.getAll("organisationId").forEach((id) => query.append("organisationId", id));
  return proxyUser(`/api/v1/playback/events?${query}`);
}
