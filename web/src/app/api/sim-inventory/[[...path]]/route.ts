import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
type Context = { params: Promise<{ path?: string[] }> };
async function target(request: Request, context: Context) { const { path = [] } = await context.params; return `/api/v1/operations/sims/inventory${path.length ? "/" + path.map(encodeURIComponent).join("/") : ""}${new URL(request.url).search}`; }
export async function GET(request: Request, context: Context) { return proxyUser(await target(request, context)); }
export async function POST(request: Request, context: Context) { const body = await request.json().catch(() => ({})); return proxyUser(await target(request, context), { method: "POST", body: JSON.stringify(body) }, (await context.params).path?.length ? 200 : 201); }
export async function PUT(request: Request, context: Context) { const body = await request.json().catch(() => null); if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 }); return proxyUser(await target(request, context), { method: "PUT", body: JSON.stringify(body) }); }
export async function DELETE(request: Request, context: Context) { return proxyUser(await target(request, context), { method: "DELETE" }); }
