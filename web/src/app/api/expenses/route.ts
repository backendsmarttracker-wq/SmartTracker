import { NextResponse } from "next/server";
import { proxyUser } from "@/lib/userBackend";
import { ledgerPageQuery } from "@/lib/ledgerPaging";

export async function GET(request: Request) {
  const query = ledgerPageQuery(new URL(request.url).searchParams, "expenses", "expenseDate,desc", 100);
  if (!query) return NextResponse.json({ message: "Choose a valid page and a page size of at most 200" }, { status: 400 });
  return proxyUser(`/api/v1/expenses?${query}`);
}

export async function POST(req: Request) {
  const body = await req.json().catch(() => null);
  if (!body) return NextResponse.json({ message: "Invalid body" }, { status: 400 });
  return proxyUser("/api/v1/expenses", { method: "POST", body: JSON.stringify(body) }, 201);
}
