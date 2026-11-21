import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request) { return proxyUser(`/api/v1/devices/summary${new URL(request.url).search}`); }
