import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request) { return proxyUser(`/api/v1/devices/filter${new URL(request.url).search}`); }
