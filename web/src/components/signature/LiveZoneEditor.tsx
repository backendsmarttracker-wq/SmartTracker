"use client";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useState, type FormEvent, type ReactNode } from "react";
import { FiCheck, FiChevronLeft, FiCircle, FiCornerUpLeft, FiCornerUpRight, FiEdit2, FiEdit3, FiEye, FiHexagon, FiMapPin, FiPlus, FiRotateCcw, FiSearch, FiSquare, FiTrash2, FiTriangle } from "react-icons/fi";
import { distanceM, type MapOverlay } from "../mapGeometry";
import AccountPicker from "./AccountPicker";
import { geoRequest, outlineJson, zoneOutline, type Coordinate, type Outline, type Zone } from "./geo";
import { drawClick, drawHint, drawShortHint, formatArea, outlineAreaM2, outlineComplete, type DrawTool } from "./outlineLayer";
import { useWorkspace } from "./WorkspaceContext";
import styles from "./LiveZoneEditor.module.css";

export type LiveZone = Zone & { organisationId?: string; organisationName?: string };
export type LivePlace = { id: string; name: string; latitude: number; longitude: number; radiusM: number; color?: string | null; category?: string | null; notes?: string | null; active: boolean; organisationId?: string; organisationName?: string };
export type ZonePanel = "zones" | "places";

const COLOURS = ["#2563eb", "#16a34a", "#dc2626", "#f59e0b", "#7c3aed", "#0891b2", "#db2777", "#475569"];
const PLACE_CATEGORIES = ["general", "depot", "customer", "fuel station", "workshop", "parking", "office", "warehouse", "site"];
const ZONE_TOOLS: { tool: DrawTool; label: string; icon: ReactNode; description: string }[] = [
  { tool: "POLYGON", label: "Polygon", icon: <FiHexagon />, description: "Click each corner" },
  { tool: "FREEHAND", label: "Freehand", icon: <FiEdit3 />, description: "Press and drag to trace any custom shape" },
  { tool: "RECTANGLE", label: "Rectangle", icon: <FiSquare />, description: "Click two opposite corners" },
  { tool: "CIRCLE", label: "Circle", icon: <FiCircle />, description: "Click the centre, then the edge" },
  { tool: "TRIANGLE", label: "Triangle", icon: <FiTriangle />, description: "Click three corners" },
];

/** "shape": the map is clear and a floating toolbar draws; "details": the side panel holds name, account and save. */
type Draft = { panel: ZonePanel; tool: DrawTool; id?: string; outline: Outline; past: Outline[]; future: Outline[]; stage: "shape" | "details" };
type Form = { name: string; color: string; severity: string; category: string; notes: string; active: boolean; organisationId: string };

const emptyOutline = (color: string, tool: DrawTool): Outline => ({ kind: tool === "CIRCLE" || tool === "PIN" ? "CIRCLE" : tool === "RECTANGLE" ? "RECTANGLE" : "POLYGON", points: [], radiusM: tool === "PIN" ? 100 : 500, color });
const formatRadius = (m: number) => (m >= 1000 ? `${(m / 1000).toFixed(m >= 10000 ? 0 : 1)} km` : `${Math.round(m)} m`);

/**
 * Geofences and places are created and edited on the live map itself: a floating shape toolbar draws the outline,
 * handles reshape it, and the side panel holds the details, the list and per-row actions.
 */
export function useZoneEditor({ panel, openPanel, onSaved }: { panel: ZonePanel | null; openPanel: (panel: ZonePanel) => void; onSaved?: () => void }) {
  const { account, scope } = useWorkspace();
  const multiAccount = (account.roles ?? []).some((role) => ["SUPER_ADMIN", "PLATFORM_ADMIN", "PLATFORM_SUPER_ADMIN", "TENANT_ADMIN", "ADMIN"].includes(role));
  const selectedAccount = scope?.length === 1 ? scope[0] : "";
  const [zones, setZones] = useState<LiveZone[]>([]), [places, setPlaces] = useState<LivePlace[]>([]);
  const [loaded, setLoaded] = useState(false), [loadError, setLoadError] = useState(""), [revision, setRevision] = useState(0);
  const [draft, setDraft] = useState<Draft | null>(null), [form, setForm] = useState<Form | null>(null);
  const [busy, setBusy] = useState(false), [error, setError] = useState(""), [notice, setNotice] = useState("");
  const [removing, setRemoving] = useState<{ panel: ZonePanel; id: string; name: string } | null>(null);
  const [focus, setFocus] = useState<string | null>(null), [search, setSearch] = useState(""), [fitKey, setFitKey] = useState(0);

  useEffect(() => {
    const controller = new AbortController(), query = selectedAccount ? `?organisationId=${selectedAccount}` : "";
    void Promise.all([fetch(`/api/geofences${query}`, { signal: controller.signal, cache: "no-store" }), fetch(`/api/places${query}`, { signal: controller.signal, cache: "no-store" })])
      .then(async ([z, p]) => {
        const read = async (response: Response) => { const body = await response.json().catch(() => []); return Array.isArray(body) ? body : Array.isArray(body?.content) ? body.content : []; };
        if (z.ok) setZones(await read(z)); if (p.ok) setPlaces(await read(p));
        setLoadError(z.ok && p.ok ? "" : "Some zones or places could not be loaded.");
        setLoaded(true);
      }).catch(() => { if (!controller.signal.aborted) { setLoadError("Zones and places could not be loaded."); setLoaded(true); } });
    return () => controller.abort();
  }, [revision, selectedAccount]);

  const refresh = useCallback(() => { setRevision((value) => value + 1); onSaved?.(); }, [onSaved]);

  const begin = useCallback((target: ZonePanel, tool: DrawTool, existing?: LiveZone | LivePlace) => {
    setError(""); setNotice(""); setRemoving(null); openPanel(target);
    const colour = existing?.color || COLOURS[0];
    let outline = emptyOutline(colour, tool);
    if (existing && target === "zones") outline = { ...zoneOutline(existing as LiveZone), color: colour };
    if (existing && target === "places") { const p = existing as LivePlace; outline = { kind: "CIRCLE", points: [[p.longitude, p.latitude]], radiusM: Math.max(5, p.radiusM || 100), color: colour }; }
    setDraft({ panel: target, tool: existing ? (target === "places" ? "PIN" : outline.kind === "CIRCLE" ? "CIRCLE" : "POLYGON") : tool, id: existing?.id, outline, past: [], future: [], stage: "shape" });
    setForm({
      name: existing?.name ?? "", color: colour,
      severity: (existing as LiveZone | undefined)?.severity ?? "LOW",
      category: existing?.category ?? (target === "places" ? "general" : ""),
      notes: (existing as LivePlace | undefined)?.notes ?? "",
      active: existing?.active ?? true,
      organisationId: existing?.organisationId ?? selectedAccount,
    });
    setFocus(existing?.id ?? null);
  }, [openPanel, selectedAccount]);

  const cancel = useCallback(() => { setDraft(null); setForm(null); setError(""); }, []);
  const apply = useCallback((next: Outline) => setDraft((current) => current ? { ...current, outline: next, past: [...current.past.slice(-49), current.outline], future: [] } : current), []);
  const undo = useCallback(() => setDraft((d) => d && d.past.length ? { ...d, outline: d.past.at(-1)!, past: d.past.slice(0, -1), future: [d.outline, ...d.future] } : d), []);
  const redo = useCallback(() => setDraft((d) => d && d.future.length ? { ...d, outline: d.future[0], past: [...d.past, d.outline], future: d.future.slice(1) } : d), []);
  const chooseTool = (tool: DrawTool) => setDraft((d) => d ? { ...d, tool, outline: emptyOutline(d.outline.color, tool), past: [...d.past, d.outline], future: [] } : d);

  useEffect(() => {
    if (!draft) return;
    const onKey = (event: KeyboardEvent) => {
      const typing = event.target instanceof HTMLElement && /^(INPUT|TEXTAREA|SELECT)$/.test(event.target.tagName);
      if (event.key === "Escape" && !busy) { event.preventDefault(); cancel(); }
      else if (!typing && event.key === "Enter" && draft.stage === "shape" && outlineComplete(draft.tool, draft.outline)) { event.preventDefault(); setDraft({ ...draft, stage: "details" }); setFitKey((key) => key + 1); }
      else if (!typing && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "z") { event.preventDefault(); if (event.shiftKey) redo(); else undo(); }
      else if (!typing && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "y") { event.preventDefault(); redo(); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [draft, busy, cancel, undo, redo]);

  const mapClick = useCallback((point: Coordinate) => setDraft((d) => d ? { ...d, outline: drawClick(d.tool, d.outline, point, distanceM), past: [...d.past.slice(-49), d.outline], future: [] } : d), []);

  async function save(event: FormEvent) {
    event.preventDefault();
    if (!draft || !form || busy) return;
    const name = form.name.trim();
    if (!name) { setError("Enter a name."); return; }
    if (!outlineComplete(draft.tool, draft.outline)) { setError(drawHint(draft.tool, draft.outline)); setDraft({ ...draft, stage: "shape" }); return; }
    const outline = draft.outline, [lng, lat] = outline.points[0];
    setBusy(true); setError("");
    try {
      if (draft.panel === "zones") {
        await geoRequest(draft.id ? `/api/geofences/${draft.id}` : "/api/geofences", draft.id ? "PUT" : "POST", {
          name, severity: form.severity, color: form.color, active: form.active, category: form.category.trim() || null,
          geofenceType: outline.kind === "CIRCLE" ? "CIRCLE" : "POLYGON", geometryJson: outlineJson(outline),
          centerLng: lng, centerLat: lat, radiusM: outline.kind === "CIRCLE" ? outline.radiusM : null,
          ...(!draft.id && form.organisationId ? { organisationId: form.organisationId } : {}),
        });
      } else {
        await geoRequest(draft.id ? `/api/places/${draft.id}` : "/api/places", draft.id ? "PUT" : "POST", {
          name, category: form.category || "general", icon: "map-pin", color: form.color, latitude: lat, longitude: lng,
          radiusM: Math.min(50000, Math.max(5, Math.round(outline.radiusM))), notes: form.notes.trim() || null, active: form.active,
          ...(!draft.id && form.organisationId ? { organisationId: form.organisationId } : {}),
        });
      }
      setNotice(`${name} ${draft.id ? "updated" : "saved"}.`);
      setDraft(null); setForm(null); refresh();
    } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }

  async function remove() {
    if (!removing || busy) return;
    setBusy(true); setError("");
    try {
      await geoRequest(removing.panel === "zones" ? `/api/geofences/${removing.id}` : `/api/places/${removing.id}`, "DELETE");
      setNotice(`${removing.name} deleted.`); setRemoving(null); refresh();
    } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }

  async function toggleZone(zone: LiveZone) {
    if (busy) return;
    setBusy(true); setError("");
    try { await geoRequest(`/api/geofences/${zone.id}/active`, "PATCH", { active: !zone.active }); refresh(); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }

  const editingId = draft?.id;
  const overlays = useMemo<MapOverlay[]>(() => [
    ...(panel === "zones" || draft?.panel === "zones" ? zones.filter((z) => z.id !== editingId && (z.active || z.id === focus)).map((z) => ({ ...zoneOutline(z), id: z.id, name: z.name })) : []),
    ...(panel === "places" || draft?.panel === "places" ? places.filter((p) => p.id !== editingId && (p.active || p.id === focus)).map((p): MapOverlay => ({ id: p.id, name: p.name, kind: "CIRCLE", points: [[p.longitude, p.latitude]], radiusM: Math.max(5, p.radiusM), color: p.color || "var(--st-blue)", pin: true })) : []),
  ], [panel, draft?.panel, zones, places, editingId, focus]);

  const missing = !draft || !form ? "" : !outlineComplete(draft.tool, draft.outline) ? (draft.panel === "places" ? "Place the pin on the map" : "Finish drawing the shape on the map") : !form.name.trim() ? "Add a name" : "";
  const area = draft && draft.panel === "zones" ? outlineAreaM2(draft.outline) : 0;
  const measure = !draft ? "" : draft.outline.kind === "CIRCLE" && draft.outline.points.length
    ? `Radius ${formatRadius(draft.outline.radiusM)}${draft.panel === "zones" ? ` · ${formatArea(area)}` : ""}`
    : draft.outline.points.length >= 3 ? `${draft.outline.points.length} vertices · ${formatArea(area)}` : draft.outline.points.length ? `${draft.outline.points.length} vertex${draft.outline.points.length === 1 ? "" : "es"}` : "";

  const finishShape = () => { if (draft && outlineComplete(draft.tool, draft.outline)) { setDraft({ ...draft, stage: "details" }); setFitKey((key) => key + 1); } };
  // Shape step: the side panel steps aside and one compact toolbar floats over the map.
  const toolbar = draft && draft.stage === "shape" ? (
    <div className={styles.drawbar} role="toolbar" aria-label={draft.panel === "places" ? "Place the pin" : "Geofence drawing tools"}>
      <div className={styles.drawbarRow}>
        {draft.panel === "zones" ? ZONE_TOOLS.map((item) => (
          <button key={item.tool} type="button" className={styles.tool} aria-pressed={draft.tool === item.tool} title={`${item.label} — ${item.description}`} aria-label={item.label} onClick={() => chooseTool(item.tool)}>{item.icon}</button>
        )) : <span className={styles.tool} aria-hidden="true" data-on="true"><FiMapPin /></span>}
        <span className={styles.sep} aria-hidden="true" />
        <button type="button" className={styles.tool} title="Undo (Ctrl+Z)" aria-label="Undo" disabled={!draft.past.length} onClick={undo}><FiCornerUpLeft /></button>
        <button type="button" className={styles.tool} title="Redo (Ctrl+Y)" aria-label="Redo" disabled={!draft.future.length} onClick={redo}><FiCornerUpRight /></button>
        <button type="button" className={styles.tool} title="Clear" aria-label="Clear" disabled={!draft.outline.points.length} onClick={() => apply({ ...draft.outline, kind: emptyOutline(draft.outline.color, draft.tool).kind, points: [] })}><FiRotateCcw /></button>
        <span className={styles.sep} aria-hidden="true" />
        <button type="button" className={styles.textButton} onClick={cancel}>Cancel</button>
        <button type="button" className={styles.doneButton} disabled={!outlineComplete(draft.tool, draft.outline)} title="Continue to details (Enter)" onClick={finishShape}><FiCheck />Done</button>
      </div>
      <p className={styles.drawbarHint} role="status" aria-live="polite">
        <strong>{draft.panel === "places" ? "Place" : ZONE_TOOLS.find((item) => item.tool === draft.tool)?.label}</strong> · {drawShortHint(draft.tool, draft.outline)}{measure ? ` · ${measure}` : ""}
      </p>
    </div>
  ) : null;

  function editor() {
    if (!draft || !form) return null;
    const zone = draft.panel === "zones";
    return <form className={styles.editor} onSubmit={save}>
      <div className={styles.editorHead}>
        <button type="button" className={styles.back} aria-label="Back to list" title="Back to list (Esc)" disabled={busy} onClick={cancel}><FiChevronLeft /></button>
        <h3>{draft.id ? `Edit ${zone ? "geofence" : "place"}` : `New ${zone ? "geofence" : "place"}`}</h3>
      </div>
      <div className={styles.scroll}>
        <div className={styles.shapeRow}>
          <span className={styles.shapeIcon} aria-hidden="true">{zone ? (ZONE_TOOLS.find((item) => item.tool === draft.tool)?.icon ?? <FiHexagon />) : <FiMapPin />}</span>
          <span><strong>{zone ? ZONE_TOOLS.find((item) => item.tool === draft.tool)?.label ?? "Shape" : "Pin"}</strong><small>{measure || "Not drawn yet"}</small></span>
          <button type="button" className="st-button st-small" disabled={busy} onClick={() => setDraft({ ...draft, stage: "shape" })}><FiEdit3 />{zone ? "Edit shape" : "Move pin"}</button>
        </div>
        {error && <p role="alert" className="st-error">{error}</p>}
        <div className={styles.group}>
          <span className={styles.groupLabel}>Details</span>
          <label className={styles.field}><span>Name</span><input className="st-input" required maxLength={200} placeholder={zone ? "e.g. Apapa depot" : "e.g. Ikeja fuel station"} value={form.name} disabled={busy} autoFocus onChange={(e) => setForm({ ...form, name: e.target.value })} /></label>
          {!draft.id && multiAccount && <div className={styles.field}><span>Account</span><AccountPicker compact endpoint="/api/accounts" label="Account" emptyLabel={account.organisationId ? "My account" : "SmartTracker (default)"} value={form.organisationId} disabled={busy} onChange={(id) => setForm({ ...form, organisationId: id })} /></div>}
          {zone ? <div className={styles.field}><span>Priority</span><div className={styles.segmented} role="radiogroup" aria-label="Priority">{(["LOW", "MEDIUM", "HIGH"] as const).map((level) => <button key={level} type="button" role="radio" aria-checked={form.severity === level} disabled={busy} onClick={() => setForm({ ...form, severity: level })}>{level.charAt(0) + level.slice(1).toLowerCase()}</button>)}</div></div>
            : <label className={styles.field}><span>Category</span><select className="st-input" value={form.category} disabled={busy} onChange={(e) => setForm({ ...form, category: e.target.value })}>{PLACE_CATEGORIES.map((c) => <option key={c} value={c}>{c.charAt(0).toUpperCase() + c.slice(1)}</option>)}</select></label>}
          {draft.outline.kind === "CIRCLE" && draft.outline.points.length > 0 && <label className={styles.field}><span>{zone ? "Radius" : "Arrival radius"}</span><div className={styles.unit}><input className="st-input" type="number" min={zone ? 20 : 5} max={50000} step={1} required value={Math.round(draft.outline.radiusM)} disabled={busy} onChange={(e) => { const value = Number(e.target.value); if (Number.isFinite(value) && value > 0) apply({ ...draft.outline, radiusM: Math.min(50000, value) }); }} /><em>m</em></div></label>}
          <div className={styles.field}><span>Colour</span><div className={styles.swatches}>{COLOURS.map((c) => <button key={c} type="button" aria-label={`Colour ${c}`} aria-pressed={form.color === c} style={{ background: c }} disabled={busy} onClick={() => { setForm({ ...form, color: c }); setDraft({ ...draft, outline: { ...draft.outline, color: c } }); }} />)}</div></div>
          {!zone && <label className={styles.field}><span>Notes</span><textarea className="st-input" rows={2} maxLength={5000} value={form.notes} disabled={busy} onChange={(e) => setForm({ ...form, notes: e.target.value })} /></label>}
          <label className={styles.switch}><span><strong>Active</strong><small>Used for alerts and reports</small></span><input type="checkbox" role="switch" checked={form.active} disabled={busy} onChange={(e) => setForm({ ...form, active: e.target.checked })} /></label>
        </div>
      </div>
      <footer className={styles.footer}>
        <small>{missing || (draft.id ? "Ready to save changes" : "Ready to save")}</small>
        <button type="button" className="st-button" disabled={busy} onClick={cancel}>Cancel</button>
        <button className="st-button st-primary" disabled={busy || !!missing}>{busy ? "Saving…" : draft.id ? "Save changes" : "Save"}</button>
      </footer>
    </form>;
  }

  function list(target: ZonePanel) {
    const zone = target === "zones";
    const rows: (LiveZone | LivePlace)[] = (zone ? zones : places).filter((row) => !search.trim() || row.name.toLowerCase().includes(search.trim().toLowerCase()));
    const total = zone ? zones.length : places.length;
    return <div className={styles.list}>
      <div className={styles.listHead}>
        <label className={styles.search}><FiSearch aria-hidden="true" /><input placeholder={zone ? "Search geofences" : "Search places"} value={search} onChange={(e) => setSearch(e.target.value)} /></label>
      </div>
      {!loaded ? [0, 1, 2].map((i) => <div key={i} className="st-zone-skeleton" />) : rows.length === 0 ? <div className="st-zone-empty"><FiMapPin aria-hidden="true" /><strong>{total ? "No matches" : zone ? "No geofences yet" : "No points of interest yet"}</strong><p>{zone ? "Draw zones around depots, sites or routes. Entry and exit alerts start once saved." : "Save depots, customers and fuel stations to see arrivals and departures."}</p></div>
        : <>
          <p className="st-zone-count">{rows.length} {zone ? (rows.length === 1 ? "geofence" : "geofences") : (rows.length === 1 ? "place" : "places")}</p>
          {rows.map((row) => {
            const z = row as LiveZone, p = row as LivePlace;
            const detail = zone ? [z.geofenceType === "CIRCLE" ? `Circle · ${formatRadius(z.radiusM ?? 0)}` : "Polygon", z.severity && z.severity !== "LOW" ? `${z.severity.toLowerCase()} priority` : null]
              : [p.category ? p.category.charAt(0).toUpperCase() + p.category.slice(1) : "Place", `${formatRadius(p.radiusM)} radius`];
            if (!selectedAccount && row.organisationName) detail.push(row.organisationName);
            const confirming = removing?.id === row.id;
            return <article key={row.id} className={`${styles.row}${focus === row.id ? ` ${styles.focused}` : ""}`}>
              <button type="button" className={styles.rowMain} onClick={() => setFocus(row.id)} title="Show on map">
                <span className={styles.dot} style={{ background: row.color || "var(--st-blue)" }} aria-hidden="true" />
                <span><strong>{row.name}</strong><small>{detail.filter(Boolean).join(" · ")}</small></span>
              </button>
              {zone ? <button type="button" className={`st-zone-state${row.active ? " is-on" : ""}`} disabled={busy} title={row.active ? "Switch off" : "Switch on"} onClick={() => void toggleZone(z)}>{row.active ? "Active" : "Off"}</button>
                : <span className={`st-zone-state${row.active ? " is-on" : ""}`}>{row.active ? "Active" : "Off"}</span>}
              <span className={styles.rowActions}>
                <button type="button" aria-label={`Show ${row.name}`} title="Show on map" onClick={() => setFocus(row.id)}><FiEye /></button>
                <button type="button" aria-label={`Edit ${row.name}`} title="Edit on map" disabled={busy} onClick={() => begin(target, zone ? "POLYGON" : "PIN", row)}><FiEdit2 /></button>
                <button type="button" aria-label={`Delete ${row.name}`} title="Delete" disabled={busy} onClick={() => setRemoving({ panel: target, id: row.id, name: row.name })}><FiTrash2 /></button>
              </span>
              {confirming && <div className={styles.confirm} role="alertdialog" aria-label={`Delete ${row.name}`}>
                <span>Delete <b>{row.name}</b>? Alert rules that name it stop matching it.</span>
                <button type="button" className="st-button st-small" disabled={busy} onClick={() => setRemoving(null)}>Keep</button>
                <button type="button" className="st-button st-small st-danger" disabled={busy} onClick={() => void remove()}>{busy ? "Deleting…" : "Delete"}</button>
              </div>}
            </article>;
          })}
        </>}
      <Link className="st-zone-manage" href={zone ? "/app/geofences" : "/app/control/pois"}>Open the {zone ? "geofence" : "place"} register (import / export) ↗</Link>
    </div>;
  }

  function panelContent(target: ZonePanel) {
    const zone = target === "zones";
    return <div className={styles.panel}>
      {loadError && <p className={styles.notice} role="status">{loadError}</p>}
      {notice && !draft && <p className={styles.success} role="status">{notice}</p>}
      {draft?.panel === target ? editor() : <>
        <button type="button" className={`st-button st-primary ${styles.newButton}`} onClick={() => begin(target, zone ? "POLYGON" : "PIN")}><FiPlus />{zone ? "New geofence" : "New place"}</button>
        {error && <p role="alert" className="st-error">{error}</p>}
        {list(target)}
      </>}
    </div>;
  }

  return {
    toolbar,
    panelContent,
    begin,
    drawing: !!draft,
    /** While the shape is drawn the side panel steps aside so the whole map is free. */
    hidePanel: !!draft && draft.stage === "shape",
    overlays,
    focus,
    zonesCount: zones.filter((z) => z.active).length,
    placesCount: places.filter((p) => p.active).length,
    mapProps: draft ? {
      draft: { ...draft.outline, pin: draft.panel === "places" }, onDraftChange: apply, onMapClick: draft.stage === "shape" ? mapClick : undefined, drawing: draft.stage === "shape",
      draftFitKey: fitKey,
      freehand: draft.tool === "FREEHAND" && draft.outline.points.length === 0,
      onFreehand: (points: Coordinate[]) => apply({ ...draft.outline, kind: "POLYGON", points }),
    } : {},
  };
}
