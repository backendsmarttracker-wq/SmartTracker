const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function videoLiveOperation(method: string, path: string[]): boolean {
  if (!path.length) return method === "POST";
  if (!uuid.test(path[0])) return false;
  if (path.length === 1) return ["GET", "DELETE"].includes(method);
  if (path.length === 2) return method === "POST" && ["heartbeat", "whep"].includes(path[1]);
  if (path.length === 3 && path[1] === "hls") return method === "GET" && /^[A-Za-z0-9_-]{1,100}\.(m3u8|ts|mp4|m4s)$/.test(path[2]);
  return path.length === 3 && path[1] === "whep" && uuid.test(path[2]) && ["PATCH", "DELETE"].includes(method);
}
export function videoRecorderOperation(method: string, path: string[]): boolean {
  if (path.length === 1 && path[0] === "settings") return ["GET", "PUT"].includes(method);
  if (path.length === 1 && path[0] === "alarm-settings") return method === "POST";
  if (path.length === 1 && ["messages", "passthrough"].includes(path[0])) return method === "POST";
  if (path.length === 2 && path[0] === "recordings" && uuid.test(path[1])) return method === "GET";
  if (path.length === 1) return path[0] === "status" && method === "GET"
    || path[0] === "commands" && ["GET", "POST"].includes(method)
    || ["enrolment", "recording-upload"].includes(path[0]) && method === "POST";
  return path.length === 3 && path[0] === "recording-upload" && uuid.test(path[1]) && path[2] === "control" && method === "POST";
}
export function videoMediaQuery(search: URLSearchParams): string | null {
  if ([...search.keys()].some(key => key !== "token") || search.getAll("token").length !== 1) return null;
  const token = search.get("token") ?? "";
  return /^\d{10,12}\.[A-Za-z0-9_-]{43}$/.test(token) ? `?token=${encodeURIComponent(token)}` : null;
}
