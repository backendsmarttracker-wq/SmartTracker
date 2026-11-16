import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

export async function GET(req: Request) {
  const { searchParams } = new URL(req.url);
  const deviceId = searchParams.get("deviceId");
  const from = searchParams.get("from");
  const to = searchParams.get("to");
  if (!deviceId || !from || !to) return NextResponse.json({ message: "Device and date range are required" }, { status: 400 });
  const query = new URLSearchParams({ deviceId, from, to, limit: searchParams.get("limit") ?? "5000" });
  if(searchParams.get("scopeEmpty")==="true")return NextResponse.json({message:"Select an account to view history."},{status:400});
  searchParams.getAll("organisationId").forEach((id)=>query.append("organisationId",id));
  return proxyUser(`/api/v1/playback?${query}`);
}
