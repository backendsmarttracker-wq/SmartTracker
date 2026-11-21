import { userFetch } from "@/lib/userBackend";
import { LEDGER_SORTS, ledgerPageQuery } from "@/lib/ledgerPaging";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** One server page per request: page/size/sort and the account scope pass through; devices and drivers also support search. */
export async function GET(request: Request, context: { params: Promise<{ kind: string }> }) {
  const { kind } = await context.params;
  if (!Object.hasOwn(LEDGER_SORTS, kind)) return Response.json({ message: "Unknown fleet records" }, { status: 404 });
  const input = new URL(request.url).searchParams;
  const query = ledgerPageQuery(input, kind, kind === "devices" ? null : "id,asc");
  if (!query) return Response.json({ message: "Choose a valid page and a page size of at most 200" }, { status: 400 });
  const page = Number(query.get("page")), size = Number(query.get("size"));
  if (kind === "devices" || kind === "drivers") {
    const search = (input.get("search") ?? "").trim().slice(0, 120);
    if (search) query.set("search", search);
  }
  // Every ledger is scoped server-side, so paging and totals describe the selected accounts only.
  const accounts = input.getAll("organisationId");
  if (accounts.length > 1000 || accounts.some((id) => !UUID.test(id))) return Response.json({ message: "Select valid tenant accounts." }, { status: 400 });
  accounts.forEach((id) => query.append("organisationId", id));
  try {
    const response = await userFetch(`/api/v1/${kind}?${query}`);
    const body = await response.json().catch(() => null);
    if (!response.ok) return Response.json(body ?? { message: "Records could not be loaded" }, { status: response.status });
    if (!body || !Array.isArray(body.content)) return Response.json({ message: "Records returned an incomplete response" }, { status: 502 });
    return Response.json({ content: body.content, totalElements: body.totalElements ?? body.content.length, totalPages: body.totalPages ?? 1, number: body.number ?? page, size: body.size ?? size }, { headers: { "cache-control": "private, no-store" } });
  } catch (cause) {
    const unauthorized = cause instanceof Error && cause.message === "UNAUTHENTICATED";
    return Response.json({ message: unauthorized ? "Unauthorized" : "Records could not be loaded" }, { status: unauthorized ? 401 : 503 });
  }
}
