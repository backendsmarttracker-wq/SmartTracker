import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

export async function GET(request: Request) {
  const ids = new URL(request.url).searchParams.getAll("organisationId");
  if (ids.length > 1000 || ids.some((id) => !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)))
    return NextResponse.json({ message: "Select valid tenant accounts." }, { status: 400 });
  const params = new URLSearchParams();
  ids.forEach((id) => params.append("organisationId", id));
  return proxyUser(`/api/v1/dashboard/snapshot?${params}`);
}
