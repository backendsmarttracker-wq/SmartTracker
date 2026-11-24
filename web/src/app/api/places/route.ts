import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export async function GET(request: Request) {
  const account = new URL(request.url).searchParams.get("organisationId");
  if (account && !UUID.test(account)) return NextResponse.json({ message: "Invalid account" }, { status: 400 });
  return proxyUser(`/api/v1/places${account ? `?organisationId=${account}` : ""}`);
}
export async function POST(request: Request) {
  const body = await request.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/places", { method: "POST", body: JSON.stringify(body) }, 201);
}
