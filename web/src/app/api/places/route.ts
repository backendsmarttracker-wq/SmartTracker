import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
export async function GET() { return proxyUser("/api/v1/places"); }
export async function POST(request: Request) {
  const body = await request.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/places", { method: "POST", body: JSON.stringify(body) }, 201);
}
