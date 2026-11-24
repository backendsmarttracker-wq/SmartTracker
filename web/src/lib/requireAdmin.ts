import { NextResponse } from "next/server";
import { adminFetch } from "./adminBackend";

/**
 * Call at the top of any API route handler that requires Super Admin access.
 * Returns null if the request is authorised, or a 403 NextResponse to return immediately.
 */
export async function requireAdmin(request?: Request): Promise<NextResponse | null> {
  const { headers } = await import("next/headers");
  const incoming = request ?? new Request("http://local/", { headers: { cookie: (await headers()).get("cookie") ?? "" } });
  try {
    const response = await adminFetch(incoming, "/api/v1/users/me", { signal: AbortSignal.timeout(5000) });
    if (!response.ok) return NextResponse.json({ message: "Admin session required" }, { status: response.status === 401 || response.status === 403 ? 403 : 503 });
    const user = await response.json();
    return Array.isArray(user.roles) && user.roles.includes("SUPER_ADMIN") ? null : NextResponse.json({ message: "Super admin access required" }, { status: 403 });
  } catch (cause) {
    if (cause instanceof Error && cause.message === "UNAUTHENTICATED") return NextResponse.json({ message: "Forbidden: Super Admin access required." }, { status: 403 });
    return NextResponse.json({ message: "Admin session could not be verified" }, { status: 503 });
  }
}
