import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request) {
  const source = new URL(request.url).searchParams, query = new URLSearchParams();
  for (const key of ["page", "size", "sort", "search"]) { const value = source.get(key); if (value !== null) query.set(key, value); }
  source.getAll("organisationId").forEach((id) => query.append("organisationId", id));
  return proxyUser(`/api/v1/fuel/sensors?${query}`);
}
