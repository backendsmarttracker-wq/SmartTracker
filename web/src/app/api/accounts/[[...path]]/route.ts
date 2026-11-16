import { proxyAccounts, type AccountRouteContext } from "@/lib/proxyAccounts";
export const GET = (request: Request, context: AccountRouteContext) => proxyAccounts(request, context);
export const POST = (request: Request, context: AccountRouteContext) => proxyAccounts(request, context);
export const PUT = (request: Request, context: AccountRouteContext) => proxyAccounts(request, context);
export const DELETE = (request: Request, context: AccountRouteContext) => proxyAccounts(request, context);
export const PATCH = (request: Request, context: AccountRouteContext) => proxyAccounts(request, context);
