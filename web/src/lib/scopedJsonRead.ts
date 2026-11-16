import { scopedReads } from "./scopedReadCache";
import { redirectIfUnauthorized } from "./clientSession";

export function scopedJsonRead<T>(url: string, key: string, signal?: AbortSignal): Promise<T> {
  return scopedReads.get(key, async (sharedSignal) => {
    const response = await fetch(url, { cache: "no-store", credentials: "same-origin", signal: sharedSignal });
    if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
    const value = await response.json().catch(() => null);
    if (!response.ok) throw Error(value?.message ?? "Records could not be loaded.");
    if (value === null) throw Error("The server returned an incomplete response.");
    return value as T;
  }, signal);
}
