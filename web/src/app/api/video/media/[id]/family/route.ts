import { proxyUser } from "@/lib/userBackend";
export async function GET(_request: Request, context: { params: Promise<{ id: string }> }) {
  const { id } = await context.params;
  const response = await proxyUser(`/api/v1/video/media/${encodeURIComponent(id)}/family`);
  response.headers.set("cache-control", "private, no-store");
  return response;
}
