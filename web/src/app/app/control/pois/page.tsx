"use client";
import { useEffect, useMemo, useState } from "react";
import dynamic from "next/dynamic";
import { FiPlus, FiUpload, FiX } from "react-icons/fi";
import DataTable, { type Column } from "@/components/signature/DataTable";
import PageHeader from "@/components/signature/PageHeader";
import SummaryCards from "@/components/signature/SummaryCards";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import ImportDialog from "@/components/signature/ImportDialog";
import { pageById } from "@/components/signature/navigation";
import { type DataRow } from "@/components/signature/data";
import { geoRequest, type Coordinate, type Outline } from "@/components/signature/geo";
import styles from "../../geofences/geofences.module.css";

const ShapeMap = dynamic(() => import("@/components/signature/ShapeMap"), { ssr: false });
type Place = { id?: string; name: string; category: string; icon: string; color: string; latitude: number | null; longitude: number | null; radiusM: number; notes: string; active: boolean };
const EMPTY: Place = { name: "", category: "general", icon: "map-pin", color: "#2563eb", latitude: null, longitude: null, radiusM: 50, notes: "", active: true };
const KEYS = ["name", "category", "icon", "color", "latitude", "longitude", "radiusM", "notes", "active"];
const CATEGORIES = ["general", "depot", "warehouse", "customer", "fuel", "office", "workshop", "parking", "border"];
const columns: Column[] = [{ key: "name", label: "Name" }, { key: "category", label: "Category" }, { key: "latitude", label: "Latitude", numeric: true }, { key: "longitude", label: "Longitude", numeric: true }, { key: "radiusM", label: "Radius (m)", numeric: true }, { key: "icon", label: "Icon" }, { key: "active", label: "Status", render: (row) => row.active ? "Active" : "Inactive" }, { key: "notes", label: "Notes" }];
function outline(place: Place): Outline { return { kind: "CIRCLE", points: place.longitude != null && place.latitude != null ? [[place.longitude, place.latitude]] : [], radiusM: Math.max(1, place.radiusM), color: place.color || "var(--st-blue)" }; }

export default function PlacesPage() {
  const [loading, setLoading] = useState(true), [loaded, setLoaded] = useState(false), [status, setStatus] = useState("");
  const [places, setPlaces] = useState<Place[]>([]), [revision, setRevision] = useState(0), [editor, setEditor] = useState<Place | null>(null);
  const [focus, setFocus] = useState<string | null>(null), [removing, setRemoving] = useState<Place | null>(null), [importing, setImporting] = useState(false), [error, setError] = useState(""), [busy, setBusy] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    const start = setTimeout(() => {
    setLoading(true); setLoaded(false); setError("");
    void fetch("/api/places", { signal: controller.signal }).then(async (response) => { if (!response.ok) throw new Error("Places could not be loaded."); const rows = await response.json(); if (!controller.signal.aborted) { setPlaces(rows); setLoaded(true); } }).catch((failure) => { if (!controller.signal.aborted) setError(failure.message); }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 0);
    return () => { clearTimeout(start); controller.abort(); };
  }, [revision]);
  const outlines = useMemo(() => places.filter((place) => !status || place.active === (status === "active")).map((place) => ({ ...outline(place), id: place.id, name: place.name })), [places, status]);
  function edit(row?: DataRow) { setError(""); setEditor(row ? { ...row } as unknown as Place : { ...EMPTY }); setFocus(row ? String(row.id) : null); }
  async function save(event: React.FormEvent) {
    event.preventDefault(); if (!editor || busy) return;
    if (editor.latitude == null || editor.longitude == null) { setError("Click the map or enter both coordinates."); return; }
    setBusy(true); setError("");
    try { await geoRequest(editor.id ? `/api/places/${editor.id}` : "/api/places", editor.id ? "PUT" : "POST", editor); setEditor(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  function pick(point: Coordinate) { if (editor) setEditor({ ...editor, longitude: point[0], latitude: point[1] }); }
  function paste(event: React.ClipboardEvent<HTMLInputElement>) {
    const pair = event.clipboardData.getData("text").trim().split(/[,;\s]+/).map(Number);
    if (pair.length === 2 && pair.every(Number.isFinite) && Math.abs(pair[0]) <= 90 && Math.abs(pair[1]) <= 180 && editor) { event.preventDefault(); setEditor({ ...editor, latitude: pair[0], longitude: pair[1] }); }
  }
  async function remove() {
    if (!removing || busy) return; setBusy(true); setError("");
    try { await geoRequest(`/api/places/${removing.id}`, "DELETE"); setRemoving(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <div className={styles.page}>
    <PageHeader page={pageById("pois")!} onRefresh={() => setRevision((value) => value + 1)} actions={<button className="st-button st-primary" onClick={() => edit()}><FiPlus />Add place</button>} />
    <SummaryCards loading={loading} active={status} onFilter={(value) => setStatus(status === value ? "" : value)} cards={[
      { label: "Total places", value: loaded ? places.length : null, accent: "blue", icon: "map-pin", filter: "" },
      { label: "Active", value: loaded ? places.filter((place) => place.active).length : null, accent: "green", icon: "activity", filter: "active" },
      { label: "Inactive", value: loaded ? places.filter((place) => !place.active).length : null, accent: "violet", icon: "history", filter: "inactive" },
    ]} />
    {error && !removing && <p className="st-error" role="alert">{error}</p>}
    <div className={styles.mapArea}>
      <ShapeMap outlines={outlines} focus={focus} draft={editor ? outline(editor) : undefined} onPick={editor ? pick : undefined} onChange={editor ? (value) => setEditor({ ...editor, longitude: value.points[0][0], latitude: value.points[0][1], radiusM: value.radiusM }) : undefined} />
      {editor && <form className={styles.editor} onSubmit={save}>
        <header><h2>{editor.id ? "Edit place" : "Add place"}</h2><button type="button" className="st-icon-button" aria-label="Close editor" onClick={() => setEditor(null)} disabled={busy}><FiX /></button></header>
        <p className={styles.hint}>Click the map to place the pin, or enter coordinates. Paste “lat, lng” into either coordinate field.</p>
        <label>Name<input required maxLength={200} value={editor.name} onChange={(event) => setEditor({ ...editor, name: event.target.value })} /></label>
        <label>Category<select value={editor.category} onChange={(event) => setEditor({ ...editor, category: event.target.value })}>{Array.from(new Set([...CATEGORIES, editor.category])).map((value) => <option key={value}>{value}</option>)}</select></label>
        <label>Icon<select value={editor.icon} onChange={(event) => setEditor({ ...editor, icon: event.target.value })}>{Array.from(new Set(["map-pin", "warehouse", "fuel", "office", "parking", "workshop", editor.icon])).map((icon) => <option key={icon}>{icon}</option>)}</select></label>
        <label>Colour<input type="color" value={editor.color} onChange={(event) => setEditor({ ...editor, color: event.target.value })} /></label>
        <label>Latitude<input type="number" step="any" min={-90} max={90} required value={editor.latitude ?? ""} onPaste={paste} onChange={(event) => setEditor({ ...editor, latitude: event.target.value === "" ? null : Number(event.target.value) })} /></label>
        <label>Longitude<input type="number" step="any" min={-180} max={180} required value={editor.longitude ?? ""} onPaste={paste} onChange={(event) => setEditor({ ...editor, longitude: event.target.value === "" ? null : Number(event.target.value) })} /></label>
        <label>Radius (m)<input type="number" min={0} max={50000} required value={editor.radiusM} onChange={(event) => setEditor({ ...editor, radiusM: Number(event.target.value) })} /></label>
        <label>Notes<textarea maxLength={5000} value={editor.notes ?? ""} onChange={(event) => setEditor({ ...editor, notes: event.target.value })} /></label>
        <label><input type="checkbox" checked={editor.active} onChange={(event) => setEditor({ ...editor, active: event.target.checked })} />Active</label>
        <footer><button type="button" className="st-button" disabled={busy} onClick={() => setEditor(null)}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save place"}</button></footer>
      </form>}
    </div>
    <DataTable id="places" endpoint="/api/places" rowFilter={(row) => !status || !!row.active === (status === "active")} columns={columns} exportColumns={KEYS.map((key) => ({ key, label: key }))} refreshKey={revision} onEdit={edit} onDelete={(row) => { setError(""); setRemoving(row as unknown as Place); }} actions={<button className="st-button" onClick={() => setImporting(true)}><FiUpload />Import</button>} rowActions={(row) => [
      { label: "Show on map", onClick: () => setFocus(String(row.id)) },
      { label: "Show on live map", href: `/app/devices?place=${encodeURIComponent(String(row.id))}` },
    ]} />
    <ConfirmDialog open={!!removing} title="Delete place" message={`Delete ${removing?.name ?? "this place"}?`} confirmLabel="Delete place" busy={busy} error={error} onConfirm={() => void remove()} onClose={() => { if (!busy) { setRemoving(null); setError(""); } }} />
    {importing && <ImportDialog title="Import places" noun="places" columns={KEYS} requiredColumn="name" sample="Depot,depot,map-pin,#2563eb,-1.2921,36.8219,50,Main depot,true" onClose={() => setImporting(false)} onImported={() => setRevision((value) => value + 1)} importRows={async (rows) => {
      let created = 0; const failed: { row: number; imei: string; message: string }[] = [];
      for (let i = 0; i < rows.length; i++) { const row = rows[i]; try {
        if (!row.latitude?.trim() || !row.longitude?.trim()) throw new Error("Latitude and longitude are required.");
        if (row.active && !["true", "false"].includes(row.active.toLowerCase())) throw new Error("Active must be true or false.");
        await geoRequest("/api/places", "POST", { ...row, latitude: Number(row.latitude), longitude: Number(row.longitude), radiusM: row.radiusM ? Number(row.radiusM) : 50, category: row.category || "general", icon: row.icon || "map-pin", color: row.color || null, active: (row.active ?? "").toLowerCase() !== "false" }); created++;
      } catch (failure) { failed.push({ row: i + 2, imei: row.name, message: (failure as Error).message }); } }
      return { created, failed };
    }} />}
  </div>;
}
