import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request) {
  const input = new URL(request.url).searchParams, params = new URLSearchParams();
  for (const key of ["after", "limit", "search", "kind"]) { const value = input.get(key); if (value !== null) params.set(key, value); }
  input.getAll("organisationId").forEach((id) => params.append("organisationId", id));
  return proxyUser(`/api/v1/devices/cursor?${params}`);
}
