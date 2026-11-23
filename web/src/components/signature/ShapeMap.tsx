"use client";
import "leaflet/dist/leaflet.css";
import { useEffect, useRef, useState } from "react";
import type { Map as MapInstance, LayerGroup } from "leaflet";
import { type Coordinate, type Outline } from "./geo";
import { attachBasemap, type Basemap } from "../basemap";

/** The same outline is rendered while drawing and after saving. Handles edit the saved vertices. */
export default function ShapeMap({ outlines = [], draft, onChange, focus, onPick }: { outlines?: (Outline & { id?: string; name?: string })[]; draft?: Outline; onChange?: (outline: Outline) => void; focus?: string | null; onPick?: (point: Coordinate) => void }) {
  const container = useRef<HTMLDivElement>(null), map = useRef<MapInstance | null>(null), layers = useRef<LayerGroup | null>(null);
  const current = useRef({ draft, onChange, onPick });
  const basemap = useRef<Basemap | null>(null);
  const [ready, setReady] = useState(false);
  useEffect(() => { current.current = { draft, onChange, onPick }; }, [draft, onChange, onPick]);
  useEffect(() => {
    let disposed = false;
    let observer: ResizeObserver | undefined;
    void import("leaflet").then((L) => {
      if (disposed || !container.current) return;
      // Lagos by default; saved shapes are fitted below. The shared basemap (Mapbox GL with a token, else Esri) replaces
      // direct OpenStreetMap tiles, which the content policy blocks and OSM's tile policy does not allow for apps.
      const instance = L.map(container.current).setView([6.5244, 3.3792], 11);
      basemap.current = attachBasemap(L, instance, "outdoors");
      map.current = instance; layers.current = L.layerGroup().addTo(instance);
      instance.on("click", (event) => {
        const { draft: value, onChange: change, onPick: pick } = current.current;
        const point: Coordinate = [event.latlng.lng, event.latlng.lat];
        if (pick) { pick(point); return; }
        if (!value || !change) return;
        if (value.kind === "CIRCLE") {
          if (!value.points.length) change({ ...value, points: [point] });
          else change({ ...value, radiusM: Math.round(instance.distance([value.points[0][1], value.points[0][0]], event.latlng)) });
        } else if (value.kind === "RECTANGLE") {
          if (!value.points.length || value.points.length === 4) change({ ...value, points: [point] });
          else { const a = value.points[0]; change({ ...value, points: [a, [point[0], a[1]], point, [a[0], point[1]]] }); }
        } else change({ ...value, points: [...value.points, point] });
      });
      observer = new ResizeObserver(() => instance.invalidateSize()); observer.observe(container.current);
      setReady(true);
    });
    return () => { disposed = true; observer?.disconnect(); basemap.current?.remove(); basemap.current = null; map.current?.remove(); map.current = null; };
  }, []);
  useEffect(() => {
    if (!ready) return;
    let disposed = false;
    void import("leaflet").then((L) => {
      if (disposed || !layers.current) return;
      const group = layers.current; group.clearLayers();
      const render = (outline: Outline, editable = false, name?: string) => {
        const points = outline.points.map(([lng, lat]) => L.latLng(lat, lng));
        if (!points.length) return;
        const color = outline.color.startsWith("var(") ? getComputedStyle(container.current!).getPropertyValue("--st-blue").trim() : outline.color;
        const shape = outline.kind === "CIRCLE" ? L.circle(points[0], { radius: Math.max(1, outline.radiusM), color })
          : points.length >= 3 ? L.polygon(points, { color, fillOpacity: 0.18 }) : L.polyline(points, { color });
        shape.addTo(group); if (name) shape.bindTooltip(name);
        if (!editable) return;
        points.forEach((point, index) => {
          const handle = L.marker(point, { draggable: true, icon: L.divIcon({ html: '<span style="display:block;width:14px;height:14px;border:2px solid var(--st-blue);border-radius:50%;background:var(--st-surface)"></span>', className: "st-geometry-handle", iconSize: [14, 14], iconAnchor: [7, 7] }) }).addTo(group);
          handle.bindTooltip(outline.kind === "CIRCLE" ? "Drag centre" : `Drag vertex ${index + 1}; right-click to remove`);
          handle.on("dragend", () => { const p = handle.getLatLng(); const next = [...outline.points]; next[index] = [p.lng, p.lat]; onChange?.({ ...outline, kind: outline.kind === "RECTANGLE" ? "POLYGON" : outline.kind, points: next }); });
          handle.on("contextmenu", () => { if (outline.kind !== "CIRCLE") onChange?.({ ...outline, kind: "POLYGON", points: outline.points.filter((_, i) => i !== index) }); });
        });
        if (outline.kind === "POLYGON" && points.length >= 3) points.forEach((point, i) => {
          const end = points[(i + 1) % points.length];
          L.circleMarker([(point.lat + end.lat) / 2, (point.lng + end.lng) / 2], { radius: 5, color, fillOpacity: 1 }).addTo(group).bindTooltip("Insert vertex").on("click", (event) => {
            L.DomEvent.stopPropagation(event); const next = [...outline.points]; next.splice(i + 1, 0, [(point.lng + end.lng) / 2, (point.lat + end.lat) / 2]); onChange?.({ ...outline, points: next });
          });
        });
        if (outline.kind === "CIRCLE") {
          const east = L.latLng(points[0].lat, points[0].lng + outline.radiusM / (111320 * Math.max(0.001, Math.cos(points[0].lat * Math.PI / 180))));
          const handle = L.marker(east, { draggable: true, icon: L.divIcon({ html: '<span style="display:block;width:14px;height:14px;background:var(--st-blue);border:2px solid var(--st-surface)"></span>', className: "st-radius-handle", iconSize: [14, 14] }) }).addTo(group);
          handle.bindTooltip("Drag radius").on("dragend", () => onChange?.({ ...outline, radiusM: Math.round(map.current!.distance(points[0], handle.getLatLng())) }));
        }
      };
      outlines.forEach((outline) => render(outline, false, outline.name)); if (draft) render(draft, true);
    });
    return () => { disposed = true; };
  }, [ready, outlines, draft, onChange]);
  useEffect(() => {
    if (!ready || !map.current) return;
    const selected = focus ? outlines.filter((outline) => outline.id === focus) : outlines;
    const points = selected.flatMap((outline) => outline.points);
    if (points.length) map.current.fitBounds(points.map(([lng, lat]) => [lat, lng] as [number, number]), { padding: [40, 40], maxZoom: 15 });
  }, [ready, focus, outlines]);
  return <div ref={container} style={{ height: "100%", minHeight: 420, width: "100%", isolation: "isolate" }} aria-label="Draw and edit geofence boundaries" />;
}
