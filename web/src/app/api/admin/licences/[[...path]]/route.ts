import { proxyLicences, type LicenceRouteContext } from "@/lib/proxyLicences";
export const GET = (request: Request, context: LicenceRouteContext) => proxyLicences(request, context, true);
export const POST = (request: Request, context: LicenceRouteContext) => proxyLicences(request, context, true);
