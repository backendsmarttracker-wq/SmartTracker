"use client";
import { useEffect, useMemo, useState } from "react";
import { distanceM, type MapOverlay } from "../mapGeometry";
import { type Coordinate, type Zone, zoneOutline } from "./geo";
import styles from "./LiveMapTools.module.css";
type Vehicle = { id: string; name?: string; vehiclePlate?: string };
type Fix = { latitude?: number; longitude?: number };
type Place = { id: string; name: string; latitude: number; longitude: number; radiusM: number; color?: string; active: boolean };
export function useLiveMapTools({ vehicles, fixes, selected, onSelect, requestedZone, requestedPlace }: { vehicles: Vehicle[]; fixes: Record<string, Fix>; selected: string | null; onSelect: (id: string) => void; requestedZone: string | null; requestedPlace: string | null }) {
  const [zones, setZones] = useState<Zone[]>([]), [places, setPlaces] = useState<Place[]>([]), [error, setError] = useState("");
  const [showZones, setShowZones] = useState(!!requestedZone), [showPlaces, setShowPlaces] = useState(!!requestedPlace);
  const [focus, setFocus] = useState<string | null>(requestedZone ?? requestedPlace), [ruler, setRuler] = useState(false), [points, setPoints] = useState<Coordinate[]>([]);
  const [nearby, setNearby] = useState(false), [origin, setOrigin] = useState<Coordinate | null>(null), [radius, setRadius] = useState(5);
  useEffect(() => {
    const controller = new AbortController();
    void Promise.all([fetch("/api/geofences", { signal: controller.signal }), fetch("/api/places", { signal: controller.signal })]).then(async ([geofences, pois]) => {
      if (geofences.ok) setZones(await geofences.json());
      if (pois.ok) setPlaces(await pois.json());
      if (!geofences.ok || !pois.ok) setError("Some map layers could not be loaded.");
    }).catch(() => { if (!controller.signal.aborted) setError("Map layers could not be loaded."); });
    return () => controller.abort();
  }, []);
  const overlays = useMemo<MapOverlay[]>(() => [
    ...(showZones ? zones.filter((zone) => zone.active || zone.id === requestedZone).map((zone) => ({ ...zoneOutline(zone), id: zone.id, name: zone.name })) : []),
    ...(showPlaces ? places.filter((place) => place.active || place.id === requestedPlace).map((place): MapOverlay => ({ id: place.id, name: place.name, kind: "CIRCLE", points: [[place.longitude, place.latitude]], radiusM: Math.max(5, place.radiusM), color: place.color || "var(--st-blue)" })) : []),
  ], [showZones, showPlaces, zones, places, requestedZone, requestedPlace]);
  const metres = points.reduce((sum, point, i) => sum + (i ? distanceM(points[i - 1], point) : 0), 0);
  const results = useMemo(() => !nearby || !origin ? [] : [
    ...vehicles.flatMap((vehicle) => { const fix = fixes[vehicle.id]; return fix?.latitude != null && fix.longitude != null ? [{ id: vehicle.id, kind: "vehicle", name: vehicle.vehiclePlate || vehicle.name || "Vehicle", distance: distanceM(origin, [fix.longitude, fix.latitude]) }] : []; }),
    ...places.filter((place) => place.active).map((place) => ({ id: place.id, kind: "place", name: place.name, distance: distanceM(origin, [place.longitude, place.latitude]) })),
  ].filter((result) => result.distance <= radius * 1000).sort((a, b) => a.distance - b.distance), [nearby, origin, radius, vehicles, fixes, places]);
  const pick = (point: Coordinate) => { if (ruler) setPoints((old) => old.length < 200 ? [...old, point] : old); else if (nearby) setOrigin(point); };
  const controls = <details className={styles.controls} open={undefined}><summary className="st-button">Map tools</summary><div className={styles.body}>
    {error && <p role="alert">{error}</p>}
    <label><input type="checkbox" checked={showZones} onChange={(event) => setShowZones(event.target.checked)} />Geofences</label>
    <label><input type="checkbox" checked={showPlaces} onChange={(event) => setShowPlaces(event.target.checked)} />Places</label>
    {(showZones || showPlaces) && <label>Focus place<select value={focus ?? ""} onChange={(event) => setFocus(event.target.value || null)}><option value="">Choose a place</option>{overlays.map((overlay) => <option key={overlay.id} value={overlay.id}>{overlay.name}</option>)}</select></label>}
    <button className="st-button" aria-pressed={ruler} onClick={() => { setRuler(!ruler); setNearby(false); }}>Ruler {ruler ? "on" : "off"}</button>
    {ruler && <><p>Click map points to measure: {(metres / 1000).toFixed(2)} km</p><div className={styles.row}><button className="st-button st-small" disabled={!points.length} onClick={() => setPoints((old) => old.slice(0, -1))}>Undo</button><button className="st-button st-small" disabled={!points.length} onClick={() => setPoints([])}>Clear</button></div></>}
    <button className="st-button" aria-pressed={nearby} onClick={() => { setNearby(!nearby); setRuler(false); const fix = selected ? fixes[selected] : null; if (fix?.latitude != null && fix.longitude != null) setOrigin([fix.longitude, fix.latitude]); }}>Nearby</button>
    {nearby && <><p>Click the map or use the selected vehicle as the centre.</p><label>Radius (km)<input type="number" min={0.1} max={500} step={0.1} value={radius} onChange={(event) => setRadius(Math.max(0.1, Math.min(500, Number(event.target.value))))} /></label><button className="st-button st-small" disabled={!selected || fixes[selected]?.latitude == null} onClick={() => { const fix = fixes[selected!]; if (fix.latitude != null && fix.longitude != null) setOrigin([fix.longitude, fix.latitude]); }}>Use selected vehicle</button>{origin && <><p>{results.length} nearby · {origin[1].toFixed(4)}, {origin[0].toFixed(4)}</p>{results.length ? results.map((result) => <button key={result.kind + result.id} className={styles.result} onClick={() => { if (result.kind === "vehicle") onSelect(result.id); else { setShowPlaces(true); setFocus(result.id); } }}><span>{result.name}<small>{result.kind}</small></span><b>{(result.distance / 1000).toFixed(2)} km</b></button>) : <p>No vehicles or places in this radius.</p>}</>}</>}
  </div></details>;
  return { controls, nearbyActive: nearby, mapProps: { overlays, overlayFocus: focus, measurePoints: ruler ? points : [], onMapClick: ruler || nearby ? pick : undefined } };
}
