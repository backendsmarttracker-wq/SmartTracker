import { proxyUser } from "@/lib/userBackend";
export async function GET(request: Request, context: { params: Promise<{ module: string }> }) {
  const { module } = await context.params;
  if (!["control", "video", "maintenance"].includes(module)) return Response.json({ message: "Workspace not found." }, { status: 404 });
  const source = new URL(request.url).searchParams, query = new URLSearchParams();
  source.getAll("organisationId").forEach((id) => query.append("organisationId", id));
  return proxyUser(`/api/v1/workspaces/${module}/overview?${query}`);
}
