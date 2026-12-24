"use client";
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { FiActivity, FiFlag, FiHexagon, FiMaximize2, FiPlus, FiTarget, FiX } from "react-icons/fi";
import { distanceM, type MapOverlay } from "../mapGeometry";
import { type Coordinate, type Zone, zoneOutline } from "./geo";
import styles from "./LiveMapTools.module.css";
import { useZoneEditor, type ZonePanel } from "./LiveZoneEditor";
type Vehicle = { id: string; name?: string; vehiclePlate?: string };
type Fix = { latitude?: number; longitude?: number };
type Place = { id: string; name: string; latitude: number; longitude: number; radiusM: number; color?: string; active: boolean };
export function useLiveMapTools({ vehicles, fixes, selected, onSelect, requestedZone, requestedPlace, panel = null, openPanel = () => {} }: { vehicles: Vehicle[]; fixes: Record<string, Fix>; selected: string | null; onSelect: (id: string) => void; requestedZone: string | null; requestedPlace: string | null; panel?: ZonePanel | null; openPanel?: (panel: ZonePanel) => void }) {
  const [layerRevision, setLayerRevision] = useState(0);
  const editor = useZoneEditor({ panel, openPanel, onSaved: () => setLayerRevision((value) => value + 1) });
  const [zones, setZones] = useState<Zone[]>([]), [places, setPlaces] = useState<Place[]>([]), [error, setError] = useState("");
  const [showZones, setShowZones] = useState(!!requestedZone), [showPlaces, setShowPlaces] = useState(!!requestedPlace);
  const [focus, setFocus] = useState<string | null>(requestedZone ?? requestedPlace), [ruler, setRuler] = useState(false), [points, setPoints] = useState<Coordinate[]>([]);
  const [nearby, setNearby] = useState(false), [origin, setOrigin] = useState<Coordinate | null>(null), [radius, setRadius] = useState(5);
  useEffect(() => {
    const controller = new AbortController();
    void Promise.all([fetch("/api/geofences", { signal: controller.signal }), fetch("/api/places", { signal: controller.signal })]).then(async ([geofences, pois]) => {
      // A malformed layer response must never take the map down.
      if (geofences.ok) { const body = await geofences.json().catch(() => []); setZones(Array.isArray(body) ? body : Array.isArray(body?.content) ? body.content : []); }
      if (pois.ok) { const body = await pois.json().catch(() => []); setPlaces(Array.isArray(body) ? body : Array.isArray(body?.content) ? body.content : []); }
      const failed = [!geofences.ok && geofences.status !== 400 && "geofences", !pois.ok && pois.status !== 400 && "places"].filter(Boolean);
      if (failed.length) setError(`Could not load ${failed.join(" and ")}.`);
    }).catch(() => { if (!controller.signal.aborted) setError("Map layers could not be loaded."); });
    return () => controller.abort();
  }, [layerRevision]);
  const overlays = useMemo<MapOverlay[]>(() => [
    ...(showZones ? zones.filter((zone) => zone.active || zone.id === requestedZone).map((zone) => ({ ...zoneOutline(zone), id: zone.id, name: zone.name })) : []),
    ...(showPlaces ? places.filter((place) => place.active || place.id === requestedPlace).map((place): MapOverlay => ({ id: place.id, name: place.name, kind: "CIRCLE", points: [[place.longitude, place.latitude]], radiusM: Math.max(5, place.radiusM), color: place.color || "var(--st-blue)", pin: true })) : []),
  ], [showZones, showPlaces, zones, places, requestedZone, requestedPlace]);
  const metres = points.reduce((sum, point, i) => sum + (i ? distanceM(points[i - 1], point) : 0), 0);
  const results = useMemo(() => !nearby || !origin ? [] : [
    ...vehicles.flatMap((vehicle) => { const fix = fixes[vehicle.id]; return fix?.latitude != null && fix.longitude != null ? [{ id: vehicle.id, kind: "vehicle", name: vehicle.vehiclePlate || vehicle.name || "Vehicle", distance: distanceM(origin, [fix.longitude, fix.latitude]) }] : []; }),
    ...places.filter((place) => place.active).map((place) => ({ id: place.id, kind: "place", name: place.name, distance: distanceM(origin, [place.longitude, place.latitude]) })),
  ].filter((result) => result.distance <= radius * 1000).sort((a, b) => a.distance - b.distance), [nearby, origin, radius, vehicles, fixes, places]);
  const pick = (point: Coordinate) => { if (ruler) setPoints((old) => old.length < 200 ? [...old, point] : old); else if (nearby) setOrigin(point); };
  const zoneCount = zones.filter((zone) => zone.active).length, placeCount = places.filter((place) => place.active).length;
  const centreOnSelected = () => { const fix = selected ? fixes[selected] : null; if (fix?.latitude != null && fix.longitude != null) setOrigin([fix.longitude, fix.latitude]); };
  const distance = metres >= 1000 ? `${(metres / 1000).toFixed(2)} km` : `${Math.round(metres)} m`;
  const layerHint = (count: number) => (count ? `${count} active` : "None yet");
  const clearFocus = (on: boolean) => { if (!on) setFocus(null); };
  const options = <>
    {error && <p className={styles.notice} role="status">{error}</p>}
    <SwitchRow icon={<FiHexagon />} label="Geofences" hint={layerHint(zoneCount)} on={showZones} disabled={!zoneCount && !showZones} onChange={(on) => { setShowZones(on); clearFocus(on); }} />
    <SwitchRow icon={<FiFlag />} label="Places" hint={layerHint(placeCount)} on={showPlaces} disabled={!placeCount && !showPlaces} onChange={(on) => { setShowPlaces(on); clearFocus(on); }} />
    {(showZones || showPlaces) && overlays.length > 0 && <label className={styles.field}><span>Jump to</span><select value={focus ?? ""} onChange={(event) => setFocus(event.target.value || null)}><option value="">Choose a zone or place</option>{overlays.map((overlay) => <option key={overlay.id} value={overlay.id}>{overlay.name}</option>)}</select></label>}
    <SwitchRow icon={<FiMaximize2 />} label="Ruler" hint="Click the map to measure a distance" on={ruler} onChange={(on) => { setRuler(on); setNearby(false); }} />
    {ruler && <div className={styles.readout}>
      <strong>{distance}</strong>
      <small>{points.length ? `${points.length} point${points.length === 1 ? "" : "s"} · click the map to add` : "Click the map to start measuring"}</small>
      <div className={styles.row}><button type="button" className="st-button st-small" disabled={!points.length} onClick={() => setPoints((old) => old.slice(0, -1))}>Undo</button><button type="button" className="st-button st-small" disabled={!points.length} onClick={() => setPoints([])}>Clear</button></div>
    </div>}
    <SwitchRow icon={<FiTarget />} label="Nearby" hint="Vehicles and places around a point" on={nearby} onChange={(on) => { setNearby(on); setRuler(false); if (on) centreOnSelected(); }} />
    {nearby && <div className={styles.readout}>
      <div className={styles.row}>
        <label className={styles.radius}><span>Radius</span><input type="number" min={0.1} max={500} step={0.5} value={radius} onChange={(event) => setRadius(Math.max(0.1, Math.min(500, Number(event.target.value) || 0.1)))} /><em>km</em></label>
        <button type="button" className="st-button st-small" disabled={!selected || fixes[selected]?.latitude == null} onClick={centreOnSelected}>Selected vehicle</button>
      </div>
      <small>{origin ? `${results.length} within ${radius} km` : "Click the map or use the selected vehicle as the centre"}</small>
      {origin && results.length > 0 && <div className={styles.results}>{results.slice(0, 50).map((result) => <button type="button" key={result.kind + result.id} className={styles.result} onClick={() => { if (result.kind === "vehicle") onSelect(result.id); else { setShowPlaces(true); setFocus(result.id); } }}><span>{result.name}<small>{result.kind === "vehicle" ? "Vehicle" : "Place"}</small></span><b>{result.distance >= 1000 ? `${(result.distance / 1000).toFixed(1)} km` : `${Math.round(result.distance)} m`}</b></button>)}</div>}
    </div>}
    <div className={styles.draw} role="group" aria-label="Draw">
      <button type="button" className="st-button" onClick={() => { setRuler(false); setNearby(false); editor.begin("zones", "POLYGON"); }}><FiPlus aria-hidden="true" />New geofence</button>
      <button type="button" className="st-button" onClick={() => { setRuler(false); setNearby(false); editor.begin("places", "PIN"); }}><FiPlus aria-hidden="true" />New place</button>
    </div>
  </>;
  /** With the options closed, a running ruler or nearby search stays readable (and can be switched off) on the map. */
  const activeTool = (onOpen: () => void) => (ruler || nearby) && !editor.drawing ? (
    <div className={styles.active}>
      <span role="status">
        <strong>{ruler ? distance : origin ? `${results.length} within ${radius} km` : "Nearby"}</strong>
        <small>{ruler ? (points.length ? "Click the map to add points" : "Click the map to start measuring") : origin ? "Click the map to move the centre" : "Click the map to choose a centre"}</small>
      </span>
      {ruler && <button type="button" className="st-button st-small" disabled={!points.length} onClick={() => setPoints((old) => old.slice(0, -1))}>Undo</button>}
      {nearby && <button type="button" className="st-button st-small" onClick={onOpen}>{origin ? "Show list" : "Options"}</button>}
      <button type="button" className="st-icon-button" aria-label={ruler ? "Turn the ruler off" : "Turn nearby off"} onClick={() => { setRuler(false); setNearby(false); }}><FiX /></button>
    </div>
  ) : null;
  // Layers switched on in the map options plus whatever the geofence/place panel shows; the editor's draft replaces its saved shape.
  const merged = [...editor.overlays, ...overlays.filter((overlay) => !editor.overlays.some((item) => item.id === overlay.id) && !(editor.drawing && overlay.id === editor.focus))];
  return {
    options, activeTool, nearbyActive: nearby, drawToolbar: editor.toolbar, zonePanel: editor.panelContent, hideZonePanel: editor.hidePanel,
    mapProps: { overlays: merged, overlayFocus: editor.focus ?? focus, measurePoints: ruler ? points : [], onMapClick: ruler || nearby ? pick : undefined, ...editor.mapProps },
  };
}

/** One map option: icon, label with a hint, and a switch. */
function SwitchRow({ icon, label, hint, on, disabled, onChange }: { icon: ReactNode; label: string; hint: string; on: boolean; disabled?: boolean; onChange: (on: boolean) => void }) {
  return (
    <label className={styles.switchRow}>
      <span className={styles.switchIcon} aria-hidden="true">{icon}</span>
      <span>{label}<small>{hint}</small></span>
      <input type="checkbox" role="switch" checked={on} disabled={disabled} onChange={(event) => onChange(event.target.checked)} />
    </label>
  );
}

type MapOptionsProps = {
  mapStyles: { id: string; label: string }[];
  active: string;
  onStyle: (id: string) => void;
  trail: { on: boolean; disabled: boolean; hint: string; onChange: (on: boolean) => void };
  onClose: () => void;
  children: ReactNode;
};
/** Slide-over with the map style and everything that can be shown on the map. Changes apply at once. */
export function MapOptions({ mapStyles, active, onStyle, trail, onClose, children }: MapOptionsProps) {
  const close = useRef<HTMLButtonElement>(null);
  useEffect(() => { close.current?.focus({ preventScroll: true }); }, []);
  return (
    <aside id="st-map-options" className="st-map-options" aria-label="Map options">
      <header className={styles.optionsHead}>
        <h2>Map options</h2>
        <button ref={close} type="button" className="st-icon-button" aria-label="Close map options" onClick={onClose}><FiX size={18} /></button>
      </header>
      <div className={styles.optionsBody}>
        <section className={styles.section} aria-label="Map style">
          <h3>Map style</h3>
          <div className={styles.styleGrid}>
            {mapStyles.map((item) => (
              <button key={item.id} type="button" aria-pressed={active === item.id} onClick={() => onStyle(item.id)}>
                <span className={styles.thumb} data-look={item.id} aria-hidden="true" />
                {item.label}
              </button>
            ))}
          </div>
        </section>
        <section className={styles.section} aria-label="Map view">
          <h3>Map view</h3>
          <SwitchRow icon={<FiActivity />} label="Live trail" hint={trail.hint} on={trail.on} disabled={trail.disabled} onChange={trail.onChange} />
          {children}
        </section>
      </div>
    </aside>
  );
}
