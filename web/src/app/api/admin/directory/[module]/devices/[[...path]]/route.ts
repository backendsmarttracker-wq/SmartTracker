import { proxyDeviceDirectory, type DirectoryContext } from "@/lib/proxyDeviceDirectory";
export async function GET(request: Request, context: DirectoryContext) { return proxyDeviceDirectory(request, context, true); }
