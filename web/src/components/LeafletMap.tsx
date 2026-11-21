"use client";
import "leaflet/dist/leaflet.css";
import "./LeafletMap.css";
import { useEffect, useRef, useState } from "react";
import type { Map as Leaflet, Marker, TileLayer, Polyline, LatLng } from "leaflet";
import type { MapProps, MarkerData } from "./MapboxMap";
import { normaliseObjectIcon } from "@/lib/objectIcons";
import { overlayRing } from "./mapGeometry";
import { popupHtmlOf } from "./markerPopup";

const ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services/";
const EMPTY_ROUTE: [number, number][] = [];
const EMPTY_AVOID: string[] = [];

/** Clustering: screen radius in px; individual vehicles from this zoom up. */
const CLUSTER_RADIUS_PX = 100;
const CLUSTER_OFF_ZOOM = 14;
/** Focus: street-level zoom, never zooming out. */
const FOCUS_ZOOM = 16;
/** Follow: pan when the vehicle is this close to an edge (share of the viewport). */
const FOLLOW_EDGE = 0.26;
const EDGE_FOLLOW_EDGE = 0.15;
/** Glide: a moving vehicle animates to its new fix over the reporting interval, within these bounds. */
const GLIDE_MIN_MS = 1000;
const GLIDE_MAX_MS = 30000;
const GLIDE_DEFAULT_MS = 8000;
/** A parked vehicle ignores GPS wander smaller than this. */
const PARKED_WANDER_M = 20;
const CARD_CLOSE_MS = 320;
const VEHICLE_PX = 34;
const VEHICLE_SELECTED_PX = 42;

const MOTION_ORDER = ["moving", "idle", "stopped", "inactive"] as const;
type Motion = (typeof MOTION_ORDER)[number];
const RING_COLOR: Record<Motion, string> = {
  moving: "#22C55E",
  idle: "#F59E0B",
  stopped: "#EF334A",
  inactive: "#94A3B8",
};

function motionOf(data: MarkerData): Motion {
  const status = String(data.status ?? "").toLowerCase();
  if (status === "moving" || status === "idle" || status === "stopped") return status;
  return "inactive";
}

function escapeText(value: string) {
  return value.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);
}

function formatCount(count: number) {
  if (count < 1000) return String(count);
  if (count < 10000) return `${Math.floor(count / 100) / 10}k`.replace(".0k", "k");
  if (count < 1000000) return `${Math.floor(count / 1000)}k`;
  return `${Math.floor(count / 100000) / 10}M`;
}

function clusterSize(count: number) {
  return count < 10 ? 38 : count < 100 ? 46 : count < 1000 ? 54 : 60;
}

/** Status ring arcs clockwise from 12 o'clock; every status present keeps at least 12 degrees. */
function statusRing(counts: Record<Motion, number>) {
  const present = MOTION_ORDER.filter((key) => counts[key] > 0);
  const total = present.reduce((sum, key) => sum + counts[key], 0);
  if (!total) return RING_COLOR.inactive;
  if (present.length === 1) return RING_COLOR[present[0]];
  const boosted = present.map((key) => Math.max(12, (counts[key] / total) * 360));
  const scale = 360 / boosted.reduce((a, b) => a + b, 0);
  let at = 0;
  const stops = present.map((key, index) => {
    const end = at + boosted[index] * scale;
    const stop = `${RING_COLOR[key]} ${at.toFixed(1)}deg ${end.toFixed(1)}deg`;
    at = end;
    return stop;
  });
  return `conic-gradient(${stops.join(", ")})`;
}

function clusterHtml(count: number, counts: Record<Motion, number>) {
  const size = clusterSize(count);
  const ring = Math.max(5, Math.round(size * 0.14));
  const label = formatCount(count);
  const font = Math.round(size * (label.length <= 2 ? 0.4 : label.length === 3 ? 0.3 : 0.25));
  const mask = `radial-gradient(farthest-side,transparent calc(100% - ${ring}px),#000 calc(100% - ${ring - 0.5}px))`;
  return `<div class="st-cluster" style="width:${size}px;height:${size}px">
    <span class="st-cluster-ring" style="background:${statusRing(counts)};-webkit-mask:${mask};mask:${mask}"></span>
    <span class="st-cluster-count" style="font-size:${font}px">${label}</span>
  </div>`;
}

const MARKER_TYPE: Record<string, string> = {
  car: "car", pickup: "car", ambulance: "car", bus: "bus", motorcycle: "motorcycle", keke: "motorcycle",
  truck: "truck", van: "truck", trailer: "truck", container: "truck", tractor: "truck", equipment: "truck",
};
const MARKER_COLOUR: Record<Motion, string> = { moving: "green", idle: "yellow", stopped: "red", inactive: "black" };

/** Nose-up vehicle picture in its status colour (green moving, yellow idle, red stopped, black inactive), turned to its heading. */
function vehicleHtml(data: MarkerData, selected: boolean) {
  const size = selected ? VEHICLE_SELECTED_PX : VEHICLE_PX;
  const type = MARKER_TYPE[normaliseObjectIcon(data.objectIcon)] ?? "car";
  const src = `/map-markers/${type}-${MARKER_COLOUR[motionOf(data)]}.webp`;
  return `<span class="st-vehicle${selected ? " is-selected" : ""}${data.moving ? " is-moving" : ""}" style="width:${size}px;height:${size}px">
    <span class="st-vehicle-rot"><img src="${src}" alt="" width="${size}" height="${size}" draggable="false" /></span>
  </span>`;
}

function metres(a: LatLng, b: LatLng) {
  return a.distanceTo(b);
}

type Glide = { from: LatLng; to: LatLng; start: number; duration: number };
type Entry = { marker: Marker; data: MarkerData; key: string; glide: Glide | null; heading: number };

export default function LeafletMap({
  markers,
  flyToId,
  followId,
  focusId = null,
  center = [3.3792, 6.5244],
  zoom = 12,
  style = "",
  className = "w-full h-full",
  onMarkerClick,
  route = EMPTY_ROUTE,
  routeProgress,
  fitRoute = true,
  onMapClick,
  cardAvoid = EMPTY_AVOID,
  overlays,
  overlayFocus,
  measurePoints,
}: MapProps) {
  const container = useRef<HTMLDivElement>(null),
    map = useRef<Leaflet | null>(null),
    library = useRef<typeof import("leaflet") | null>(null),
    vehicles = useRef(new Map<string, Entry>()),
    clusters = useRef(new Map<string, { marker: Marker; key: string }>()),
    latest = useRef<MarkerData[]>([]),
    focus = useRef<string | null>(focusId),
    follow = useRef(true),
    cameraBusy = useRef(false),
    dragging = useRef(false),
    preFocusView = useRef<{ center: LatLng; zoom: number } | null>(null),
    cardTimer = useRef<number | null>(null),
    card = useRef<HTMLDivElement | null>(null),
    cardFor = useRef<string | null>(null),
    frame = useRef<number | null>(null),
    lastFollowCheck = useRef(0),
    tiles = useRef<TileLayer[]>([]),
    initial = useRef({ center, zoom }),
    click = useRef(onMarkerClick),
    didFit = useRef(false),
    lastFly = useRef<string | null>(null),
    layout = useRef<() => void>(() => {}),
    placeCardRef = useRef<() => void>(() => {}),
    hideCardRef = useRef<() => void>(() => {});
  const routeLayer = useRef<Polyline | null>(null),
    progressLayer = useRef<Polyline | null>(null),
    routeKey = useRef(""),
    mapClick = useRef(onMapClick);
  const [ready, setReady] = useState(false),
    [error, setError] = useState("");

  useEffect(() => {
    const L = library.current, instance = map.current;
    if (!ready || !L || !instance) return;
    const group = L.layerGroup().addTo(instance);
    const fallback = getComputedStyle(container.current!).getPropertyValue("--st-blue").trim();
    (overlays ?? []).forEach((overlay) => {
      const points = overlayRing(overlay).map(([lng, lat]) => L.latLng(lat, lng));
      if (!points.length) return;
      const polygon = L.polygon(points, { color: overlay.color.startsWith("var(") ? fallback : overlay.color, fillOpacity: 0.18 }).addTo(group);
      if (overlay.name) polygon.bindTooltip(overlay.name);
    });
    if (measurePoints?.length) {
      L.polyline(measurePoints.map(([lng, lat]) => L.latLng(lat, lng)), { color: fallback, dashArray: "5 5" }).addTo(group);
      measurePoints.forEach(([lng, lat], index) => L.circleMarker([lat, lng], { radius: 5, color: fallback }).addTo(group).bindTooltip(String(index + 1)));
    }
    return () => { group.remove(); };
  }, [ready, overlays, measurePoints]);
  useEffect(() => {
    if (!ready || !overlayFocus || !map.current) return;
    const overlay = overlays?.find((item) => item.id === overlayFocus);
    const ring = overlay ? overlayRing(overlay) : [];
    if (ring.length) map.current.fitBounds(ring.map(([lng, lat]) => [lat, lng] as [number, number]), { padding: [80, 80], maxZoom: 16 });
  }, [ready, overlays, overlayFocus]);

  useEffect(() => {
    click.current = onMarkerClick;
    mapClick.current = onMapClick;
  }, [onMarkerClick, onMapClick]);

  useEffect(() => {
    let disposed = false;
    let observer: ResizeObserver | null = null;
    const entries = vehicles.current;
    const clusterEntries = clusters.current;
    import("leaflet")
      .then((L) => {
        if (disposed || !container.current) return;
        library.current = L;
        const options = initial.current;
        // CSS zoom completion timers can outlive a route. Pan/fly animations remain stoppable.
        map.current = L.map(container.current, { zoomControl: false, zoomAnimation: false }).setView(
          [options.center[1], options.center[0]],
          options.zoom,
        );
        L.control.zoom({ position: "bottomleft" }).addTo(map.current);
        map.current.on("click", (event) => mapClick.current?.([event.latlng.lng, event.latlng.lat]));
        // Dragging hands the camera to the user: follow turns off, edge-follow still keeps the vehicle in view.
        map.current.on("dragstart", () => { follow.current = false; dragging.current = true; });
        map.current.on("dragend", () => { dragging.current = false; });
        map.current.on("movestart", () => { cameraBusy.current = true; });
        map.current.on("moveend", () => { cameraBusy.current = false; layout.current(); });
        map.current.on("zoomend", () => layout.current());
        map.current.on("move zoom", () => placeCardRef.current());
        map.current.on("mousedown", () => hideCardRef.current());
        observer = new ResizeObserver(() => { if (!disposed) map.current?.invalidateSize({ animate: false }); });
        observer.observe(container.current);
        setReady(true);
      })
      .catch(() => {
        if (!disposed) setError("The map could not be loaded. Please reload this page.");
      });
    return () => {
      disposed = true;
      observer?.disconnect();
      if (frame.current) cancelAnimationFrame(frame.current);
      if (cardTimer.current) clearTimeout(cardTimer.current);
      map.current?.stop();
      map.current?.remove();
      map.current = null;
      library.current = null;
      tiles.current = [];
      routeLayer.current = null;
      progressLayer.current = null;
      entries.clear();
      clusterEntries.clear();
    };
  }, []);

  useEffect(() => {
    if (!ready || !map.current || !library.current) return;
    const L = library.current;
    const instance = map.current;
    tiles.current.forEach((layer) => instance.removeLayer(layer));
    // The chosen style decides the basemap; the workspace theme never swaps it for a dark canvas.
    const services = /satellite-streets|hybrid/i.test(style)
      ? ["World_Imagery", "Reference/World_Transportation", "Reference/World_Boundaries_and_Places"]
      : /satellite/i.test(style)
        ? ["World_Imagery"]
        : /dark/i.test(style)
          ? ["Canvas/World_Dark_Gray_Base", "Canvas/World_Dark_Gray_Reference"]
          : /light/i.test(style)
            ? ["Canvas/World_Light_Gray_Base", "Canvas/World_Light_Gray_Reference"]
            : /outdoors|terrain/i.test(style)
              ? ["World_Topo_Map"]
              : ["World_Street_Map"];
    tiles.current = services.map((service, index) =>
      L.tileLayer(ESRI + service + "/MapServer/tile/{z}/{y}/{x}", {
        attribution: index ? "" : "Tiles © Esri",
        maxZoom: 19,
        // Esri's canvas (dark/light gray) basemaps stop at z16; deeper requests return a "Map data not yet available" tile.
        maxNativeZoom: service.startsWith("Canvas/") ? 16 : 18,
      }).addTo(instance),
    );
  }, [ready, style]);

  /** Vehicle card on the focused marker: opens on hover, stays while the pointer is on it, closes shortly after. */
  function bindCard(entry: Entry) {
    const marker = entry.marker;
    marker.unbindTooltip();
    marker.closePopup();
    marker.unbindPopup();
    marker.off("mouseover").off("mouseout").off("popupopen");
    marker.on("mouseover", () => showCard(entry.data.id));
    marker.on("mouseout", scheduleCardClose);
    if (cardFor.current === entry.data.id && card.current) card.current.innerHTML = cardMarkup(popupHtmlOf(entry.data));
  }

  function cardMarkup(html: string) {
    return `<button type="button" class="st-vcard-close" aria-label="Close vehicle card">×</button>${html}`;
  }

  function cancelCardClose() {
    if (cardTimer.current) { clearTimeout(cardTimer.current); cardTimer.current = null; }
  }

  function scheduleCardClose() {
    cancelCardClose();
    cardTimer.current = window.setTimeout(hideCard, CARD_CLOSE_MS);
  }

  function hideCard() {
    cancelCardClose();
    cardFor.current = null;
    if (card.current) card.current.hidden = true;
  }

  function showCard(id: string) {
    const element = card.current, entry = vehicles.current.get(id);
    if (!element || !entry) return;
    cancelCardClose();
    if (cardFor.current !== id) { element.innerHTML = cardMarkup(popupHtmlOf(entry.data)); cardFor.current = id; }
    element.hidden = false;
    placeCard();
  }

  /**
   * Places the card beside the marker inside the free part of the map: right if it fits, else left, else above or
   * below (whichever has more room), clamped. The fleet list, the map tools and the exit-focus button are kept clear.
   */
  function placeCard() {
    const element = card.current, instance = map.current, id = cardFor.current;
    if (!element || element.hidden || !instance || !id || !container.current) return;
    const entry = vehicles.current.get(id);
    if (!entry || !instance.hasLayer(entry.marker)) { element.hidden = true; return; }
    const box = container.current.getBoundingClientRect();
    let left = 8, right = box.width - 8, top = 8;
    const bottom = box.height - 8;
    cardAvoid.forEach((selector) => {
      document.querySelectorAll<HTMLElement>(selector).forEach((obstacle) => {
        const rect = obstacle.getBoundingClientRect();
        if (!rect.width || rect.bottom <= box.top || rect.top >= box.bottom) return;
        const mid = rect.left + rect.width / 2 - box.left;
        if (rect.height > box.height * 0.5) {
          if (mid < box.width / 2) left = Math.max(left, rect.right - box.left + 8);
          else right = Math.min(right, rect.left - box.left - 8);
        } else if (rect.top - box.top < box.height * 0.3) top = Math.max(top, rect.bottom - box.top + 8);
      });
    });
    const at = instance.latLngToContainerPoint(entry.marker.getLatLng());
    if (at.x < left || at.x > right || at.y < top || at.y > bottom) { element.style.visibility = "hidden"; return; }
    element.style.visibility = "visible";
    const width = element.offsetWidth, height = element.offsetHeight, gap = VEHICLE_SELECTED_PX / 2 + 14;
    const clampY = (y: number) => Math.min(Math.max(y, top), Math.max(top, bottom - height));
    const clampX = (x: number) => Math.min(Math.max(x, left), Math.max(left, right - width));
    let x: number, y: number;
    if (at.x + gap + width <= right) { x = at.x + gap; y = clampY(at.y - height / 2); }
    else if (at.x - gap - width >= left) { x = at.x - gap - width; y = clampY(at.y - height / 2); }
    else if (at.y - top >= bottom - at.y) { x = clampX(at.x - width / 2); y = Math.max(top, at.y - gap - height); }
    else { x = clampX(at.x - width / 2); y = Math.min(at.y + gap, bottom - height); }
    element.style.transform = `translate3d(${Math.round(x)}px, ${Math.round(y)}px, 0)`;
  }

  function bindHoverLabel(entry: Entry) {
    const marker = entry.marker;
    marker.closePopup();
    marker.unbindPopup();
    marker.off("mouseover").off("mouseout").off("popupopen");
    if (cardFor.current === entry.data.id) hideCard();
    const label = entry.data.hoverLabel ?? entry.data.label ?? "Vehicle";
    marker.bindTooltip(escapeText(label), { direction: "top", offset: [0, -20], className: "st-vehicle-tooltip", opacity: 1 });
  }

  /** Lays out clusters and vehicles for the current zoom and focus. */
  layout.current = () => {
    const instance = map.current, L = library.current;
    if (!instance || !L) return;
    const focused = focus.current;
    const shown = new Set<string>();
    const clusterKeys = new Set<string>();
    const points = latest.current.filter((data) => Number.isFinite(data.lat) && Number.isFinite(data.lng) && !(data.lat === 0 && data.lng === 0));
    const singles: MarkerData[] = [];
    if (focused) {
      const only = points.find((data) => data.id === focused);
      if (only) singles.push(only);
    } else if (instance.getZoom() < CLUSTER_OFF_ZOOM && points.length > 1) {
      // Greedy screen-space clustering: each unassigned vehicle gathers everything within the radius.
      const projected = points.map((data) => ({ data, at: instance.latLngToLayerPoint([data.lat, data.lng]) }));
      const used = new Set<number>();
      projected.forEach((seed, index) => {
        if (used.has(index)) return;
        const members = [seed];
        used.add(index);
        projected.forEach((other, otherIndex) => {
          if (!used.has(otherIndex) && seed.at.distanceTo(other.at) <= CLUSTER_RADIUS_PX) { members.push(other); used.add(otherIndex); }
        });
        if (members.length === 1) { singles.push(seed.data); return; }
        const counts: Record<Motion, number> = { moving: 0, idle: 0, stopped: 0, inactive: 0 };
        members.forEach((member) => { counts[motionOf(member.data)] += 1; });
        const minId = members.map((member) => member.data.id).sort()[0];
        const identity = `cluster:${members.length}:${minId}`;
        const visual = `${members.length}|${MOTION_ORDER.map((key) => Math.round((counts[key] / members.length) * 10)).join("")}`;
        const bounds = L.latLngBounds(members.map((member) => [member.data.lat, member.data.lng] as [number, number]));
        const position = bounds.getCenter();
        clusterKeys.add(identity);
        const existing = clusters.current.get(identity);
        const icon = () => L.divIcon({ className: "st-cluster-marker", html: clusterHtml(members.length, counts), iconSize: [clusterSize(members.length), clusterSize(members.length)], iconAnchor: [clusterSize(members.length) / 2, clusterSize(members.length) / 2] });
        let marker = existing?.marker;
        if (!marker) {
          marker = L.marker(position, { icon: icon(), keyboard: true, title: `${members.length} vehicles` }).addTo(instance);
          clusters.current.set(identity, { marker, key: visual });
        } else {
          marker.setLatLng(position);
          if (existing!.key !== visual) { marker.setIcon(icon()); existing!.key = visual; }
        }
        const tip = `${members.length} vehicles: ${counts.moving} moving, ${counts.idle} idle, ${counts.stopped} stopped, ${counts.inactive} inactive`;
        marker.unbindTooltip().bindTooltip(tip, { direction: "top", offset: [0, -clusterSize(members.length) / 2], className: "st-vehicle-tooltip", opacity: 1 });
        marker.off("click").on("click", () => {
          const tiny = bounds.getNorthEast().distanceTo(bounds.getSouthWest()) < 35;
          const target = Math.min(18, Math.max(instance.getZoom() + 2, CLUSTER_OFF_ZOOM));
          if (tiny) instance.flyTo(position, target, { duration: 0.45 });
          else instance.fitBounds(bounds, { padding: [72, 72], maxZoom: target, animate: true, duration: 0.45 });
        });
      });
    } else {
      singles.push(...points);
    }
    clusters.current.forEach((entry, identity) => {
      if (!clusterKeys.has(identity)) { entry.marker.remove(); clusters.current.delete(identity); }
    });
    singles.forEach((data) => {
      shown.add(data.id);
      const selected = data.id === focused;
      const key = `${motionOf(data)}|${data.moving ? 1 : 0}|${data.objectIcon ?? ""}|${selected ? 1 : 0}`;
      const px = selected ? VEHICLE_SELECTED_PX : VEHICLE_PX;
      const icon = () => L.divIcon({ className: "st-map-marker", html: vehicleHtml(data, selected), iconSize: [px, px], iconAnchor: [px / 2, px / 2] });
      let entry = vehicles.current.get(data.id);
      if (!entry) {
        const marker = L.marker([data.lat, data.lng], { icon: icon(), keyboard: true, zIndexOffset: selected ? 1000 : 0 }).addTo(instance);
        marker.on("click", () => click.current?.(data.id));
        entry = { marker, data, key, glide: null, heading: Number(data.heading) || 0 };
        vehicles.current.set(data.id, entry);
        if (selected) bindCard(entry); else bindHoverLabel(entry);
      } else {
        const wasSelected = entry.key.endsWith("|1");
        if (!instance.hasLayer(entry.marker)) entry.marker.addTo(instance);
        if (entry.key !== key) { entry.marker.setIcon(icon()); entry.key = key; }
        entry.marker.setZIndexOffset(selected ? 1000 : 0);
        moveVehicle(entry, data, selected);
        entry.data = data;
        if (selected !== wasSelected || selected) { if (selected) bindCard(entry); else bindHoverLabel(entry); }
        else entry.marker.setTooltipContent(escapeText(data.hoverLabel ?? data.label ?? "Vehicle"));
      }
      entry.marker.setOpacity(data.stale ? 0.5 : 1);
      setHeading(entry, Number(data.heading) || 0, instance.getZoom());
    });
    vehicles.current.forEach((entry, id) => {
      if (!shown.has(id)) { entry.marker.closePopup(); entry.marker.remove(); if (!latest.current.some((data) => data.id === id)) vehicles.current.delete(id); }
    });
  };

  placeCardRef.current = placeCard;
  hideCardRef.current = hideCard;

  function setHeading(entry: Entry, heading: number, zoomLevel: number) {
    const element = entry.marker.getElement()?.querySelector<HTMLElement>(".st-vehicle-rot");
    if (!element) return;
    // Shortest turn, so a vehicle crossing north never spins the long way round.
    const delta = ((heading - entry.heading + 540) % 360) - 180;
    entry.heading += delta;
    element.style.transform = zoomLevel >= 12 ? `rotate(${entry.heading}deg)` : "";
  }

  /** The focused vehicle glides to each new fix; other vehicles move straight to it. */
  function moveVehicle(entry: Entry, data: MarkerData, selected: boolean) {
    const L = library.current;
    if (!L) return;
    const target = L.latLng(data.lat, data.lng);
    const current = entry.marker.getLatLng();
    if (!selected) { entry.glide = null; entry.marker.setLatLng(target); return; }
    if (!data.moving) {
      entry.glide = null;
      if (metres(current, target) >= PARKED_WANDER_M) entry.marker.setLatLng(target);
      return;
    }
    if (current.equals(target)) return;
    const interval = data.fixTime && entry.data.fixTime ? data.fixTime - entry.data.fixTime : GLIDE_DEFAULT_MS;
    const duration = Math.min(GLIDE_MAX_MS, Math.max(GLIDE_MIN_MS, interval > 0 ? interval : GLIDE_DEFAULT_MS));
    // An implausible jump (over 150 km/h equivalent across the glide) snaps instead of sliding across the map.
    if (metres(current, target) / (duration / 1000) > 42) { entry.glide = null; entry.marker.setLatLng(target); return; }
    entry.glide = { from: current, to: target, start: performance.now(), duration };
    startFrames();
  }

  function startFrames() {
    if (frame.current) return;
    const step = (now: number) => {
      frame.current = null;
      const L = library.current, instance = map.current;
      if (!L || !instance) return;
      let active = false;
      vehicles.current.forEach((entry) => {
        const glide = entry.glide;
        if (!glide) return;
        if (document.hidden || dragging.current) { glide.start += 16; active = true; return; }
        const progress = Math.min(1, (now - glide.start) / glide.duration);
        entry.marker.setLatLng(L.latLng(glide.from.lat + (glide.to.lat - glide.from.lat) * progress, glide.from.lng + (glide.to.lng - glide.from.lng) * progress));
        if (progress >= 1) entry.glide = null; else active = true;
      });
      if (now - lastFollowCheck.current > 150) { lastFollowCheck.current = now; keepInView(); }
      placeCard();
      if (active) frame.current = requestAnimationFrame(step);
    };
    frame.current = requestAnimationFrame(step);
  }

  /** Soft follow: pan only when the focused vehicle nears an edge, never hard-centring it. */
  function keepInView() {
    const instance = map.current, id = focus.current;
    if (!instance || !id || cameraBusy.current) return;
    const entry = vehicles.current.get(id);
    if (!entry || !instance.hasLayer(entry.marker)) return;
    const size = instance.getSize();
    const at = instance.latLngToContainerPoint(entry.marker.getLatLng());
    const pad = follow.current ? FOLLOW_EDGE : EDGE_FOLLOW_EDGE;
    const nearEdge = at.x < size.x * pad || at.x > size.x * (1 - pad) || at.y < size.y * pad || at.y > size.y * (1 - pad);
    if (nearEdge) instance.panTo(entry.marker.getLatLng(), { animate: true, duration: 3, easeLinearity: 0.2, noMoveStart: false });
  }

  useEffect(() => {
    latest.current = markers;
    if (!ready || !map.current || !library.current) return;
    layout.current();
    keepInView();
    if (!didFit.current && markers.length) {
      const positions = markers.filter((point) => Number.isFinite(point.lat) && Number.isFinite(point.lng)).map((point) => [point.lat, point.lng] as [number, number]);
      if (positions.length) {
        map.current.fitBounds(library.current.latLngBounds(positions), { padding: [50, 50], maxZoom: 14 });
        didFit.current = true;
      }
    }
  }, [markers, ready]);

  /** Focus: fly to the vehicle at street level (never zooming out); leaving focus returns to the earlier view. */
  useEffect(() => {
    const instance = map.current;
    const previous = focus.current;
    focus.current = focusId;
    follow.current = true;
    if (!ready || !instance) return;
    if (focusId) {
      const data = latest.current.find((item) => item.id === focusId);
      if (!previous) preFocusView.current = { center: instance.getCenter(), zoom: instance.getZoom() };
      layout.current();
      if (data && Number.isFinite(data.lat) && Number.isFinite(data.lng)) {
        lastFly.current = focusId;
        instance.flyTo([data.lat, data.lng], Math.max(FOCUS_ZOOM, instance.getZoom()), { duration: 0.8 });
      }
    } else {
      hideCardRef.current();
      vehicles.current.forEach((entry) => { entry.glide = null; entry.marker.closePopup(); });
      layout.current();
      const back = preFocusView.current;
      preFocusView.current = null;
      if (previous && back) instance.flyTo(back.center, back.zoom, { duration: 0.8 });
    }
  }, [focusId, ready]);

  useEffect(() => {
    if (!ready) return;
    const fit = () => {
      const points = latest.current.filter((point) => Number.isFinite(point.lat) && Number.isFinite(point.lng)).map((point) => [point.lat, point.lng] as [number, number]);
      if (points.length && library.current) {
        follow.current = false;
        map.current?.fitBounds(library.current.latLngBounds(points), { padding: [50, 50], maxZoom: 14 });
      }
    };
    window.addEventListener("st-map:fit", fit);
    return () => window.removeEventListener("st-map:fit", fit);
  }, [ready]);

  useEffect(() => {
    const instance = map.current, L = library.current;
    if (!ready || !instance || !L) return;
    const points = route.filter((point) => point.every(Number.isFinite)).map(([lng, lat]) => [lat, lng] as [number, number]);
    if (!routeLayer.current) routeLayer.current = L.polyline([], { color: "#94a3b8", weight: 6 }).addTo(instance);
    if (!progressLayer.current) progressLayer.current = L.polyline([], { color: "#1d4ed8", weight: 4 }).addTo(instance);
    routeLayer.current.setLatLngs(points);
    progressLayer.current.setLatLngs(points.slice(0, (routeProgress ?? points.length - 1) + 1));
    const key = JSON.stringify([points.length, points[0], points.at(-1)]);
    if (fitRoute && points.length && key !== routeKey.current) {
      instance.fitBounds(L.latLngBounds(points), { padding: [50, 50], maxZoom: 16 });
      routeKey.current = key;
    }
  }, [ready, route, routeProgress, fitRoute]);

  /** A single search match (without focus) still flies to its vehicle. */
  useEffect(() => {
    const instance = map.current;
    if (!flyToId || flyToId === focusId) { if (!flyToId) lastFly.current = null; return; }
    if (!ready || !instance || lastFly.current === flyToId) return;
    const data = latest.current.find((item) => item.id === flyToId);
    if (data) {
      lastFly.current = flyToId;
      instance.flyTo([data.lat, data.lng], Math.max(FOCUS_ZOOM, instance.getZoom()), { duration: 0.7 });
    }
  }, [flyToId, focusId, markers, ready]);

  useEffect(() => {
    if (!ready || !followId || !map.current) return;
    const data = latest.current.find((item) => item.id === followId);
    if (data) map.current.panTo([data.lat, data.lng]);
  }, [followId, markers, ready]);

  return (
    <div className={"st-leaflet-map " + className} style={{ position: "relative" }}>
      <div ref={container} style={{ height: "100%", width: "100%" }} />
      <div
        ref={card}
        className="st-vehicle-card"
        role="dialog"
        aria-label="Vehicle details"
        hidden
        onMouseEnter={() => cancelCardClose()}
        onMouseLeave={() => scheduleCardClose()}
        onClick={(event) => { if ((event.target as HTMLElement).closest(".st-vcard-close")) hideCard(); }}
      />
      {error && (
        <div className="st-map-load-error" role="alert">
          {error}
        </div>
      )}
    </div>
  );
}
