/** Coordinates are rounded to 4 decimals (~11 m), matching the server cache key. */
export function geocodeKey(lat: unknown, lon: unknown) {
  if (lat == null || lon == null || lat === "" || lon === "") return null;
  const latitude = Number(lat), longitude = Number(lon);
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude) || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return null;
  return `${latitude.toFixed(4)},${longitude.toFixed(4)}`;
}

type Fetcher = (url: string) => Promise<{ ok: boolean; status: number; json: () => Promise<unknown> }>;

/**
 * De-duplicates reverse-geocode lookups: one request per rounded coordinate,
 * shared by concurrent callers. Unavailable results expire so configuration changes and rate limits recover.
 */
export function createReverseGeocoder(fetcher: Fetcher, capacity = 500) {
  const results = new Map<string, { pending: Promise<string | null>; expires: number }>();
  return function lookup(lat: unknown, lon: unknown): Promise<string | null> {
    const key = geocodeKey(lat, lon);
    if (!key) return Promise.resolve(null);
    const cached = results.get(key);
    if (cached && cached.expires > Date.now()) return cached.pending;
    const [latitude, longitude] = key.split(",");
    const pending = fetcher(`/api/geocode/reverse?lat=${latitude}&lon=${longitude}`)
      .then(async (response) => {
        if (response.status === 204 || !response.ok) {
          // 204 also covers disabled providers and exhausted server budgets; retry it after a short delay.
          if (response.status === 204) {
            const entry = results.get(key);
            if (entry) entry.expires = Date.now() + 15000;
          }
          if (response.status !== 204) results.delete(key);
          return null;
        }
        const data = await response.json().catch(() => null) as { label?: unknown } | null;
        return typeof data?.label === "string" && data.label.trim() ? data.label : null;
      })
      .catch(() => { results.delete(key); return null; });
    results.set(key, { pending, expires: Infinity });
    if (results.size > capacity) results.delete(results.keys().next().value as string);
    return pending;
  };
}

export const reverseGeocode = createReverseGeocoder((url) => fetch(url, { cache: "no-store", credentials: "same-origin" }));
