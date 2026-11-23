import "mapbox-gl/dist/mapbox-gl.css";
import "./basemap.css";
import type * as LeafletNamespace from "leaflet";

type LeafletLibrary = typeof LeafletNamespace;
type LeafletMap = LeafletNamespace.Map;

const ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services/";
const MAPBOX_TOKEN = process.env.NEXT_PUBLIC_MAPBOX_TOKEN ?? "";
const MAPBOX_STYLES = {
  streets: "mapbox://styles/mapbox/streets-v12",
  satellite: "mapbox://styles/mapbox/satellite-v9",
  hybrid: "mapbox://styles/mapbox/satellite-streets-v12",
  dark: "mapbox://styles/mapbox/dark-v11",
  light: "mapbox://styles/mapbox/light-v11",
  outdoors: "mapbox://styles/mapbox/outdoors-v12",
} as const;
type StyleKind = keyof typeof MAPBOX_STYLES;
const MAPBOX_ATTRIBUTION =
  '© <a href="https://www.mapbox.com/about/maps/" target="_blank" rel="noopener">Mapbox</a> ' +
  '© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> ' +
  '<a href="https://www.mapbox.com/map-feedback/" target="_blank" rel="noopener">Improve this map</a>';

/** Any style name or URL the app uses ("streets", "mapbox://styles/mapbox/dark-v11", …) to one basemap kind. */
export function styleKind(style: string | undefined): StyleKind {
  const value = String(style ?? "");
  if (/satellite-streets|hybrid/i.test(value)) return "hybrid";
  if (/satellite/i.test(value)) return "satellite";
  if (/dark/i.test(value)) return "dark";
  if (/light/i.test(value)) return "light";
  if (/outdoors|terrain/i.test(value)) return "outdoors";
  return "streets";
}

export type Basemap = { setStyle: (style: string | undefined) => void; remove: () => void };

/**
 * Basemap under a Leaflet map. With a Mapbox public token it is one Mapbox GL JS map rendered behind Leaflet's panes
 * and kept on Leaflet's camera: GL JS is billed per map load (one per map mount; style changes reuse it) with tiles
 * included, never per tile request. Without a token, without WebGL, or if Mapbox refuses the token it falls back to
 * Esri tiles, so the map always has a basemap.
 */
export function attachBasemap(L: LeafletLibrary, map: LeafletMap, style: string | undefined): Basemap {
  let kind = styleKind(style);
  // No "Leaflet" prefix; the required data credits stay, shown compactly (ⓘ, expands on hover/focus — basemap.css).
  map.attributionControl?.setPrefix(false);
  map.getContainer().classList.add("st-compact-attribution");
  let esri: LeafletNamespace.TileLayer[] = [];
  let gl: { setStyle: (url: string) => void; remove: () => void } | null = null;
  let removed = false;
  let detach: (() => void) | null = null;

  const showEsri = () => {
    esri.forEach((layer) => map.removeLayer(layer));
    const services = kind === "hybrid"
      ? ["World_Imagery", "Reference/World_Transportation", "Reference/World_Boundaries_and_Places"]
      : kind === "satellite" ? ["World_Imagery"]
        : kind === "dark" ? ["Canvas/World_Dark_Gray_Base", "Canvas/World_Dark_Gray_Reference"]
          : kind === "light" ? ["Canvas/World_Light_Gray_Base", "Canvas/World_Light_Gray_Reference"]
            : kind === "outdoors" ? ["World_Topo_Map"] : ["World_Street_Map"];
    esri = services.map((service, index) =>
      L.tileLayer(ESRI + service + "/MapServer/tile/{z}/{y}/{x}", {
        attribution: index ? "" : 'Tiles © Esri · Addresses © <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap contributors</a>',
        maxZoom: 19,
        // Esri's canvas (dark/light gray) basemaps stop at z16; deeper requests return a "Map data not yet available" tile.
        maxNativeZoom: service.startsWith("Canvas/") ? 16 : 18,
      }).addTo(map),
    );
  };

  const fallBack = () => {
    detach?.();
    detach = null;
    gl = null;
    if (!removed) showEsri();
  };

  if (!MAPBOX_TOKEN) showEsri();
  else {
    void import("mapbox-gl").then((module) => {
      if (removed) return;
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      const mapboxgl = ((module as any).default ?? module) as any;
      const host = document.createElement("div");
      host.className = "st-basemap-gl";
      host.setAttribute("aria-hidden", "true");
      const container = map.getContainer();
      container.insertBefore(host, container.firstChild);
      const center = map.getCenter();
      let instance: {
        jumpTo: (options: object) => void; resize: () => void; remove: () => void; setStyle: (url: string) => void;
        on: (event: string, handler: (event: { error?: { status?: number; message?: string } }) => void) => void;
      };
      try {
        mapboxgl.accessToken = MAPBOX_TOKEN;
        instance = new mapboxgl.Map({
          container: host,
          style: MAPBOX_STYLES[kind],
          center: [center.lng, center.lat],
          zoom: Math.max(0, map.getZoom() - 1),
          interactive: false,
          attributionControl: false,
          logoPosition: "bottom-left",
          projection: "mercator",
          renderWorldCopies: true,
          fadeDuration: 0,
          trackResize: false,
        });
      } catch {
        host.remove();
        fallBack();
        return;
      }
      // Leaflet's 256 px tiles at zoom z match GL's 512 px tiles at z - 1.
      const sync = () => {
        const view = map.getCenter();
        instance.jumpTo({ center: [view.lng, view.lat], zoom: Math.max(0, map.getZoom() - 1), bearing: 0, pitch: 0 });
      };
      const resize = () => { instance.resize(); sync(); };
      map.on("move zoom viewreset", sync);
      map.on("resize", resize);
      map.attributionControl?.addAttribution(MAPBOX_ATTRIBUTION);
      instance.on("error", (event) => {
        const status = event?.error?.status;
        if (status === 401 || status === 403) {
          console.warn("[basemap] Mapbox refused the access token; using Esri tiles instead.");
          fallBack();
        }
      });
      detach = () => {
        map.off("move zoom viewreset", sync);
        map.off("resize", resize);
        map.attributionControl?.removeAttribution(MAPBOX_ATTRIBUTION);
        instance.remove();
        host.remove();
      };
      gl = { setStyle: (url) => instance.setStyle(url), remove: () => detach?.() };
      sync();
    }).catch(() => fallBack());
  }

  return {
    setStyle(next) {
      const nextKind = styleKind(next);
      if (nextKind === kind) return;
      kind = nextKind;
      if (gl) gl.setStyle(MAPBOX_STYLES[kind]);
      else if (esri.length || !MAPBOX_TOKEN) showEsri();
    },
    remove() {
      removed = true;
      detach?.();
      detach = null;
      gl = null;
      esri.forEach((layer) => map.removeLayer(layer));
      esri = [];
    },
  };
}
