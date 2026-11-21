import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
type Context = { params: Promise<{ path?: string[] }> };
async function target(context: Context) { const { path = [] } = await context.params; return `/api/v1/location-shares${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}`; }
export async function GET(_request: Request, context: Context) { return proxyUser(await target(context)); }
export async function POST(request: Request, context: Context) { const body = await request.json().catch(() => null); if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 }); return proxyUser(await target(context), { method: "POST", body: JSON.stringify(body) }, 201); }
export async function DELETE(_request: Request, context: Context) { return proxyUser(await target(context), { method: "DELETE" }); }
