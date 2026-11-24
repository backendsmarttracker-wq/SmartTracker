import { type Outline, type Coordinate } from "./signature/geo";
export type MapOverlay = Outline & { id: string; name?: string; pin?: boolean };
export function distanceM(a: Coordinate, b: Coordinate) {
  const rad = Math.PI / 180, dLat = (b[1] - a[1]) * rad, dLng = (b[0] - a[0]) * rad;
  const value = Math.sin(dLat / 2) ** 2 + Math.cos(a[1] * rad) * Math.cos(b[1] * rad) * Math.sin(dLng / 2) ** 2;
  return 6371000 * 2 * Math.atan2(Math.sqrt(value), Math.sqrt(Math.max(0, 1 - value)));
}
export function overlayRing(outline: Outline): Coordinate[] {
  if (outline.kind !== "CIRCLE") return outline.points.length ? [...outline.points, outline.points[0]] : [];
  if (!outline.points.length) return [];
  const [lng, lat] = outline.points[0], rad = Math.PI / 180, delta = outline.radiusM / 6371000;
  return Array.from({ length: 65 }, (_, i) => {
    const bearing = i * Math.PI / 32;
    const latitude = Math.asin(Math.sin(lat * rad) * Math.cos(delta) + Math.cos(lat * rad) * Math.sin(delta) * Math.cos(bearing));
    const longitude = lng * rad + Math.atan2(Math.sin(bearing) * Math.sin(delta) * Math.cos(lat * rad), Math.cos(delta) - Math.sin(lat * rad) * Math.sin(latitude));
    return [longitude / rad, latitude / rad];
  });
}
