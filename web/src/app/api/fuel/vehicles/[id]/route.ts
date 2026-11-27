import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params, source = new URL(request.url).searchParams, query = new URLSearchParams();
  for (const key of ["from", "to"]) { const value = source.get(key); if (value) query.set(key, value); }
  return proxyUser(`/api/v1/fuel/vehicles/${encodeURIComponent(id)}?${query}`);
}
