export type Coordinate = [number, number]; // longitude, latitude
export type Zone = {
  id: string; name: string; geofenceType: "CIRCLE" | "POLYGON"; severity: string;
  geometryJson: string; centerLat: number | null; centerLng: number | null; radiusM: number | null;
  color: string | null; active: boolean; location?: string; category?: string; tagsJson?: string;
};
export type Outline = { kind: "POLYGON" | "CIRCLE" | "RECTANGLE"; points: Coordinate[]; radiusM: number; color: string };
export function zoneOutline(zone: Zone): Outline {
  if (zone.geofenceType === "CIRCLE") return { kind: "CIRCLE", points: zone.centerLng != null && zone.centerLat != null ? [[zone.centerLng, zone.centerLat]] : [], radiusM: zone.radiusM ?? 500, color: zone.color ?? "var(--st-blue)" };
  try {
    const coordinates = JSON.parse(zone.geometryJson).coordinates;
    const ring: Coordinate[] = typeof coordinates[0]?.[0] === "number" ? coordinates : coordinates[0];
    const points = [...ring];
    if (points.length > 1 && points[0][0] === points.at(-1)![0] && points[0][1] === points.at(-1)![1]) points.pop();
    return { kind: "POLYGON", points, radiusM: 500, color: zone.color ?? "var(--st-blue)" };
  } catch { return { kind: "POLYGON", points: [], radiusM: 500, color: zone.color ?? "var(--st-blue)" }; }
}
export function outlineJson(outline: Outline) {
  return JSON.stringify(outline.kind === "CIRCLE" ? { type: "Point", coordinates: outline.points[0] } : { type: "Polygon", coordinates: [[...outline.points, outline.points[0]]] });
}
export async function geoRequest(path: string, method: string, body?: unknown) {
  const response = await fetch(path, { method, ...(body ? { headers: { "content-type": "application/json" }, body: JSON.stringify(body) } : {}) });
  const result = await response.json().catch(() => null);
  if (!response.ok) throw new Error(result?.message ?? "The change could not be saved. Please retry.");
  return result;
}
