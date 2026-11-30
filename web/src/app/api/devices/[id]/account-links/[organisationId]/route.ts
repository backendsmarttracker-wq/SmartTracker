import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

type Params = { params: Promise<{ id: string; organisationId: string }> };

export async function DELETE(_: Request, { params }: Params) {
  const { id, organisationId } = await params;
  if (!/^[0-9a-f-]{36}$/i.test(organisationId)) return NextResponse.json({ message: "Invalid account" }, { status: 400 });
  return proxyUser(`/api/v1/devices/${encodeURIComponent(id)}/account-links/${encodeURIComponent(organisationId)}`, { method: "DELETE" });
}
