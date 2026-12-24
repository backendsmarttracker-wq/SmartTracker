import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function GET(request: Request) {
  const input = new URL(request.url).searchParams;
  const ids = input.getAll("organisationId"), days = Number(input.get("days") ?? 7), timeZone = input.get("timeZone") ?? "UTC";
  if (ids.length > 1000 || ids.some((id) => !UUID.test(id)))
    return NextResponse.json({ message: "Select valid tenant accounts." }, { status: 400 });
  if (!Number.isInteger(days) || days < 1 || days > 31 || !/^[A-Za-z0-9_+\-/]{1,64}$/.test(timeZone))
    return NextResponse.json({ message: "Choose a valid period." }, { status: 400 });
  const params = new URLSearchParams({ days: String(days), timeZone });
  ids.forEach((id) => params.append("organisationId", id));
  return proxyUser(`/api/v1/dashboard/trends?${params}`);
}
