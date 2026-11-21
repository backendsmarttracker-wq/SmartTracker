import { proxyAdmin } from "@/lib/adminBackend";
export async function GET(request: Request) {
  const { searchParams } = new URL(request.url);
  const qs = new URLSearchParams();
  for (const key of ["page", "size", "search"]) {
    const value = searchParams.get(key);
    if (value) qs.set(key, value.slice(0, 200));
  }
  return proxyAdmin(request, `/api/v1/admin/platform/audit-log?${qs}`);
}
