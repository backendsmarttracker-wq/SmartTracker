import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

export async function GET(req: Request) {
  const input=new URL(req.url).searchParams,query=new URLSearchParams();
  for(const key of ["page","size","search","status"])if(input.has(key))query.set(key,input.get(key)!);
  if(!query.has("size"))query.set("size","25");
  for(const key of ["sort","organisationId"])for(const value of input.getAll(key))query.append(key,value);
  return proxyUser(`/api/v1/maintenance?${query}`);
}

export async function POST(req: Request) {
  const body = await req.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/maintenance", { method: "POST", body: JSON.stringify(body) }, 201);
}
