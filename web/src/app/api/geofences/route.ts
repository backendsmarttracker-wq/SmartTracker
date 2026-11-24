import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function GET(req: Request) {
  const account = new URL(req.url).searchParams.get("organisationId");
  if (account && !UUID.test(account)) return NextResponse.json({ message: "Invalid account" }, { status: 400 });
  return proxyUser(`/api/v1/geofences${account ? `?organisationId=${account}` : ""}`);
}

export async function POST(req: Request) {
  const body = await req.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/geofences", { method: "POST", body: JSON.stringify(body) }, 201);
}
