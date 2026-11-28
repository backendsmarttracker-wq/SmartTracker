import { proxyUser } from "@/lib/userBackend";
export async function GET() { const response = await proxyUser("/api/v1/admin/video/operations"); response.headers.set("cache-control", "private, no-store"); return response; }
