import { redirectIfUnauthorized } from "./clientSession";

/** Load every server page, preserving a stable order and aborting with the caller. */
export async function fetchDirectory<T>(endpoint: string, signal?: AbortSignal): Promise<T[]> {
  const url = new URL(endpoint, window.location.origin);
  if (url.pathname === "/api/devices") return fetchCursorDirectory<T>(url, signal);
  url.searchParams.set("size", "200");
  url.searchParams.set("sort", "id,asc");
  const rows: T[] = [];
  let page = 0, totalPages = 1;
  do {
    url.searchParams.set("page", String(page));
    const response = await fetch(url.pathname + url.search, { cache: "no-store", signal });
    if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
    if (!response.ok) throw Error("The vehicle directory could not be loaded.");
    const body = await response.json();
    const content = Array.isArray(body) ? body : body?.content;
    if (!Array.isArray(content)) throw Error("The vehicle directory response is incomplete.");
    rows.push(...content);
    totalPages = Number.isSafeInteger(body?.totalPages) && body.totalPages > 0 ? body.totalPages : 1;
    page++;
  } while (page < totalPages);
  return rows;
}

async function fetchCursorDirectory<T>(url: URL, signal?: AbortSignal): Promise<T[]> {
  url.pathname = "/api/devices/cursor";
  for (const key of ["page", "size", "sort"]) url.searchParams.delete(key);
  url.searchParams.set("limit", "200");
  const rows: T[] = [], seen = new Set<string>();
  for (let page = 0; page < 1000; page++) {
    const response = await fetch(url.pathname + url.search, { cache: "no-store", signal });
    if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
    if (!response.ok) throw Error("The vehicle directory could not be loaded.");
    const value = await response.json();
    if (!Array.isArray(value.content)) throw Error("The vehicle directory response is incomplete.");
    rows.push(...value.content);
    if (!value.hasMore) return rows;
    if (typeof value.nextCursor !== "string" || seen.has(value.nextCursor)) throw Error("The vehicle directory page cursor is invalid.");
    seen.add(value.nextCursor); url.searchParams.set("after", value.nextCursor);
  }
  throw Error("This directory is too large to load at once. Narrow the tenant selection.");
}

/** The whole device directory as a JSON Response (array body), for callers written against a single fetch. */
export async function directoryResponse(endpoint = "/api/devices", signal?: AbortSignal): Promise<Response> {
  try {
    const rows = await fetchDirectory<unknown>(endpoint, signal);
    return new Response(JSON.stringify(rows), { status: 200, headers: { "content-type": "application/json" } });
  } catch (cause) {
    return new Response(JSON.stringify({ message: cause instanceof Error ? cause.message : "Directory unavailable" }), { status: 502, headers: { "content-type": "application/json" } });
  }
}
