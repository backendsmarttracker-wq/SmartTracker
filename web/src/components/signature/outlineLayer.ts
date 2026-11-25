import type { LayerGroup, Map as MapInstance } from "leaflet";
import type { Coordinate, Outline } from "./geo";

type L = typeof import("leaflet");

/** Drawing tools shared by the live map and the zone/place registers. TRIANGLE is a three-vertex polygon; PIN is a place. */
export type DrawTool = "POLYGON" | "FREEHAND" | "RECTANGLE" | "TRIANGLE" | "CIRCLE" | "PIN";

/** Applies one map click of the active tool to the outline being drawn. */
export function drawClick(tool: DrawTool, outline: Outline, point: Coordinate, distance: (a: Coordinate, b: Coordinate) => number): Outline {
  if (tool === "PIN") return { ...outline, kind: "CIRCLE", points: [point] };
  // Freehand shapes are traced by dragging; a click never adds a vertex.
  if (tool === "FREEHAND") return outline;
  if (tool === "CIRCLE") {
    if (!outline.points.length || outline.kind !== "CIRCLE") return { ...outline, kind: "CIRCLE", points: [point] };
    return { ...outline, radiusM: Math.min(50000, Math.max(20, Math.round(distance(outline.points[0], point)))) };
  }
  if (tool === "RECTANGLE") {
    if (!outline.points.length || outline.points.length >= 4) return { ...outline, kind: "RECTANGLE", points: [point] };
    const a = outline.points[0];
    return { ...outline, kind: "RECTANGLE", points: [a, [point[0], a[1]], point, [a[0], point[1]]] };
  }
  if (tool === "TRIANGLE" && outline.points.length >= 3) return { ...outline, kind: "POLYGON", points: [point] };
  return { ...outline, kind: "POLYGON", points: [...outline.points, point] };
}

/** Whether the outline has enough geometry to be saved with this tool. */
export function outlineComplete(tool: DrawTool, outline: Outline) {
  if (tool === "PIN" || tool === "CIRCLE") return outline.points.length >= 1;
  if (tool === "RECTANGLE") return outline.points.length === 4;
  return outline.points.length >= 3;
}

/** Next-step hint for the active tool. */
export function drawHint(tool: DrawTool, outline: Outline) {
  const n = outline.points.length;
  switch (tool) {
    case "PIN": return n ? "Drag the pin or click elsewhere to move it." : "Click the map where the place is.";
    case "CIRCLE": return n ? "Click the edge to set the radius, or drag the handles." : "Click the centre of the circle.";
    case "RECTANGLE": return n === 4 ? "Drag any corner to adjust." : n ? "Click the opposite corner." : "Click the first corner.";
    case "TRIANGLE": return n >= 3 ? "Drag a vertex to adjust." : `Click vertex ${n + 1} of 3.`;
    case "FREEHAND": return n >= 3 ? "Drag the handles to refine, or Clear to trace again." : "Press and drag on the map to trace any shape.";
    default: return n >= 3 ? "Keep clicking to add vertices, drag handles to adjust, right-click a vertex to remove it." : `Click to add vertices (${n}/3 minimum).`;
  }
}

function cssColour(container: HTMLElement | null, colour: string) {
  if (!colour.startsWith("var(") || !container) return colour;
  return getComputedStyle(container).getPropertyValue(colour.slice(4, -1).split(",")[0].trim()).trim() || "#2563eb";
}

/**
 * Renders an outline into a layer group. Editable outlines get draggable vertex handles, midpoint "insert vertex"
 * handles for polygons and a radius handle for circles; every edit reports the new outline through onChange.
 */
export function renderOutline(Lf: L, group: LayerGroup, map: MapInstance, outline: Outline, options: {
  editable?: boolean; name?: string; pin?: boolean; badge?: string; container?: HTMLElement | null; onChange?: (outline: Outline) => void;
} = {}) {
  const points = outline.points.map(([lng, lat]) => Lf.latLng(lat, lng));
  if (!points.length) return;
  const color = cssColour(options.container ?? null, outline.color);
  const { editable, onChange } = options;
  const shape = outline.kind === "CIRCLE" ? Lf.circle(points[0], { radius: Math.max(1, outline.radiusM), color, fillOpacity: 0.16, weight: 2 })
    : points.length >= 3 ? Lf.polygon(points, { color, fillOpacity: 0.18, weight: 2 }) : Lf.polyline(points, { color, weight: 2, dashArray: "6 6" });
  shape.addTo(group);
  if (options.name) shape.bindTooltip(options.name, { sticky: true });
  // Zoomed out, a zone shrinks to a dot that reads like a ring; a lettered badge marks it until it is big enough to see.
  if (options.badge && !editable && points.length) {
    const bounds = shape.getBounds(), centre = outline.kind === "CIRCLE" ? points[0] : bounds.getCenter();
    const badge = Lf.marker(centre, {
      keyboard: false, zIndexOffset: -100,
      icon: Lf.divIcon({ className: "st-zone-badge", html: `<span style="--zone:${color}">${options.badge}</span>`, iconSize: [24, 24], iconAnchor: [12, 12] }),
    });
    badge.bindTooltip(options.name ? `Geofence: ${options.name}` : "Geofence", { direction: "top", offset: [0, -12] });
    badge.on("click", (event) => { Lf.DomEvent.stopPropagation(event); map.fitBounds(bounds, { padding: [80, 80], maxZoom: 16 }); });
    const sync = () => {
      const a = map.latLngToContainerPoint(bounds.getNorthWest()), b = map.latLngToContainerPoint(bounds.getSouthEast());
      const small = Math.max(Math.abs(b.x - a.x), Math.abs(b.y - a.y)) < 56;
      if (small && !group.hasLayer(badge)) badge.addTo(group); else if (!small && group.hasLayer(badge)) group.removeLayer(badge);
    };
    sync();
    map.on("zoomend", sync);
    group.once("remove", () => map.off("zoomend", sync));
  }
  if (options.pin) {
    const pin = Lf.marker(points[0], {
      draggable: !!editable, keyboard: false,
      icon: Lf.divIcon({ className: "st-place-pin", html: `<span style="--pin:${color}"></span>`, iconSize: [26, 34], iconAnchor: [13, 32] }),
    }).addTo(group);
    if (options.name) pin.bindTooltip(options.name, { direction: "top", offset: [0, -30] });
    if (editable) pin.on("dragend", () => { const p = pin.getLatLng(); onChange?.({ ...outline, points: [[p.lng, p.lat]] }); });
    if (!editable) return;
  }
  if (!editable) return;
  const handleIcon = (square = false) => Lf.divIcon({
    html: `<span style="display:block;width:14px;height:14px;border:2px solid ${square ? "#fff" : color};border-radius:${square ? "3px" : "50%"};background:${square ? color : "#fff"};box-shadow:0 1px 3px rgb(0 0 0 / .35)"></span>`,
    className: "st-geometry-handle", iconSize: [14, 14], iconAnchor: [7, 7],
  });
  if (!options.pin) points.forEach((point, index) => {
    const handle = Lf.marker(point, { draggable: true, keyboard: false, icon: handleIcon() }).addTo(group);
    handle.bindTooltip(outline.kind === "CIRCLE" ? "Drag centre" : `Drag vertex ${index + 1}; right-click to remove`);
    handle.on("dragend", () => {
      const p = handle.getLatLng(), next = [...outline.points]; next[index] = [p.lng, p.lat];
      onChange?.({ ...outline, kind: outline.kind === "RECTANGLE" ? "POLYGON" : outline.kind, points: next });
    });
    handle.on("contextmenu", () => { if (outline.kind !== "CIRCLE" && outline.points.length > 3) onChange?.({ ...outline, kind: "POLYGON", points: outline.points.filter((_, i) => i !== index) }); });
  });
  if (outline.kind !== "CIRCLE" && points.length >= 3) points.forEach((point, i) => {
    const end = points[(i + 1) % points.length];
    Lf.circleMarker([(point.lat + end.lat) / 2, (point.lng + end.lng) / 2], { radius: 4, color, fillColor: "#fff", fillOpacity: 1, weight: 2 }).addTo(group).bindTooltip("Insert vertex").on("click", (event) => {
      Lf.DomEvent.stopPropagation(event);
      const next = [...outline.points]; next.splice(i + 1, 0, [(point.lng + end.lng) / 2, (point.lat + end.lat) / 2]);
      onChange?.({ ...outline, kind: "POLYGON", points: next });
    });
  });
  if (outline.kind === "CIRCLE") {
    const centre = points[0];
    const east = Lf.latLng(centre.lat, centre.lng + outline.radiusM / (111320 * Math.max(0.001, Math.cos(centre.lat * Math.PI / 180))));
    const handle = Lf.marker(east, { draggable: true, keyboard: false, icon: handleIcon(true) }).addTo(group);
    handle.bindTooltip(`Radius ${outline.radiusM >= 1000 ? `${(outline.radiusM / 1000).toFixed(2)} km` : `${outline.radiusM} m`} — drag to resize`);
    handle.on("dragend", () => onChange?.({ ...outline, radiusM: Math.min(50000, Math.max(20, Math.round(map.distance(centre, handle.getLatLng())))) }));
  }
}

/** Approximate area of an outline in square metres (local equirectangular projection; fine for zones up to ~100 km). */
export function outlineAreaM2(outline: Outline) {
  if (outline.kind === "CIRCLE") return outline.points.length ? Math.PI * outline.radiusM ** 2 : 0;
  if (outline.points.length < 3) return 0;
  const lat0 = outline.points.reduce((sum, p) => sum + p[1], 0) / outline.points.length;
  const kx = 111320 * Math.cos(lat0 * Math.PI / 180), ky = 110540;
  let twice = 0;
  outline.points.forEach((p, i) => { const q = outline.points[(i + 1) % outline.points.length]; twice += p[0] * kx * q[1] * ky - q[0] * kx * p[1] * ky; });
  return Math.abs(twice) / 2;
}
export function formatArea(m2: number) {
  if (m2 >= 1_000_000) return `${(m2 / 1_000_000).toFixed(m2 >= 10_000_000 ? 0 : 2)} km²`;
  if (m2 >= 10_000) return `${(m2 / 10_000).toFixed(1)} ha`;
  return `${Math.round(m2).toLocaleString()} m²`;
}

/** One-line hint for the on-map instruction bar. */
export function drawShortHint(tool: DrawTool, outline: Outline) {
  const n = outline.points.length;
  switch (tool) {
    case "PIN": return n ? "Drag the pin to move it" : "Click where the place is";
    case "CIRCLE": return n ? "Click the edge or drag the square handle" : "Click the centre";
    case "RECTANGLE": return n === 4 ? "Drag corners to adjust" : n ? "Click the opposite corner" : "Click the first corner";
    case "TRIANGLE": return n >= 3 ? "Drag corners to adjust" : `Click corner ${n + 1} of 3`;
    case "FREEHAND": return n >= 3 ? "Drag handles to refine" : "Press and drag to trace";
    default: return n >= 3 ? "Click to add corners · drag to adjust" : `Click to add corners (${n}/3)`;
  }
}
