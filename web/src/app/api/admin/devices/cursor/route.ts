import { proxyAdmin } from "@/lib/adminBackend";
import { requireAdmin } from "@/lib/requireAdmin";
export async function GET(request: Request) {
  const denied = await requireAdmin(); if (denied) return denied;
  const input = new URL(request.url).searchParams, query = new URLSearchParams();
  for (const key of ["after", "limit", "search", "kind"]) { const value = input.get(key); if (value !== null) query.set(key, value); }
  input.getAll("organisationId").forEach((id) => query.append("organisationId", id));
  return proxyAdmin(request, `/api/v1/devices/cursor?${query}`);
}
