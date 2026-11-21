"use client";
import { useEffect, useMemo, useState } from "react";
import dynamic from "next/dynamic";
import { FiPlus, FiUpload, FiX } from "react-icons/fi";
import PageHeader from "@/components/signature/PageHeader";
import SummaryCards from "@/components/signature/SummaryCards";
import { pageById } from "@/components/signature/navigation";
import DataTable, { type Column } from "@/components/signature/DataTable";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import ImportDialog from "@/components/signature/ImportDialog";
import { type DataRow } from "@/components/signature/data";
import { geoRequest, outlineJson, zoneOutline, type Zone, type Outline } from "@/components/signature/geo";
import styles from "./geofences.module.css";

const ShapeMap = dynamic(() => import("@/components/signature/ShapeMap"), { ssr: false });
const EXPORT_KEYS = ["name", "geofenceType", "severity", "geometryJson", "centerLat", "centerLng", "radiusM", "color", "active", "location", "category", "tagsJson"];
const EMPTY: Outline = { kind: "POLYGON", points: [], radiusM: 500, color: "#2563eb" };
const columns: Column[] = [{ key: "name", label: "Name" }, { key: "geofenceType", label: "Shape" }, { key: "status", label: "Status", render: (row) => <span className="st-status">{row.active ? "Active" : "Inactive"}</span> }, { key: "severity", label: "Severity" }, { key: "radiusM", label: "Radius (m)", numeric: true }, { key: "category", label: "Category" }, { key: "location", label: "Location" }, { key: "color", label: "Colour", render: (row) => <span style={{ borderLeft: `12px solid ${row.color || "var(--st-blue)"}`, paddingLeft: 6 }}>{String(row.color ?? "Default")}</span> }];

export default function GeofencesPage() {
  const [loading, setLoading] = useState(true), [loaded, setLoaded] = useState(false);
  const [revision, setRevision] = useState(0), [zones, setZones] = useState<Zone[]>([]);
  const [editor, setEditor] = useState<{ id?: string; name: string; severity: string; active: boolean; location: string; category: string; tagsJson?: string } | null>(null);
  const [draft, setDraft] = useState<Outline>(EMPTY), [focus, setFocus] = useState<string | null>(null);
  const [error, setError] = useState(""), [busy, setBusy] = useState(false), [removing, setRemoving] = useState<Zone | null>(null), [importing, setImporting] = useState(false);
  const [status, setStatus] = useState("all"), [kind, setKind] = useState("all");
  useEffect(() => {
    const controller = new AbortController();
    const start = setTimeout(() => {
    setLoading(true); setLoaded(false); setError("");
    void fetch("/api/geofences", { signal: controller.signal }).then(async (response) => {
      if (!response.ok) throw new Error("Geofences could not be loaded.");
      const rows = await response.json(); if (!controller.signal.aborted) { setZones(rows); setLoaded(true); }
    }).catch((failure) => { if (!controller.signal.aborted) setError(failure.message); }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 0);
    return () => { clearTimeout(start); controller.abort(); };
  }, [revision]);
  const outlines = useMemo(() => zones.filter((zone) => (status === "all" || zone.active === (status === "active")) && (kind === "all" || kind === zone.geofenceType)).map((zone) => ({ ...zoneOutline(zone), id: zone.id, name: zone.name })), [zones, status, kind]);
  function edit(row?: DataRow, duplicate = false) {
    const zone = row as unknown as Zone | undefined;
    setError("");
    setDraft(zone ? { ...zoneOutline(zone), color: zone.color ?? "#2563eb" } : EMPTY);
    setEditor({ id: duplicate ? undefined : zone?.id, name: zone ? `${zone.name}${duplicate ? " (copy)" : ""}` : "", severity: zone?.severity ?? "LOW", active: zone?.active ?? true, location: zone?.location ?? "", category: zone?.category ?? "", tagsJson: zone?.tagsJson });
    setFocus(zone?.id ?? null);
  }
  async function save(event: React.FormEvent) {
    event.preventDefault();
    if (!editor || busy) return;
    if (draft.points.length < (draft.kind === "CIRCLE" ? 1 : 3)) { setError("Draw a centre or at least three polygon vertices on the map."); return; }
    setBusy(true); setError("");
    try {
      await geoRequest(editor.id ? `/api/geofences/${editor.id}` : "/api/geofences", editor.id ? "PUT" : "POST", { ...editor, geofenceType: draft.kind === "CIRCLE" ? "CIRCLE" : "POLYGON", color: draft.color, geometryJson: outlineJson(draft), centerLng: draft.points[0][0], centerLat: draft.points[0][1], radiusM: draft.kind === "CIRCLE" ? draft.radiusM : null });
      setEditor(null); setRevision((value) => value + 1);
    } catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  async function remove() {
    if (!removing || busy) return;
    setBusy(true); setError("");
    try { await geoRequest(`/api/geofences/${removing.id}`, "DELETE"); setRemoving(null); setRevision((value) => value + 1); }
    catch (failure) { setError((failure as Error).message); } finally { setBusy(false); }
  }
  return <div className={styles.page}>
    <PageHeader page={pageById("geofences")!} tenant={false} onRefresh={() => setRevision((value) => value + 1)} actions={<button className="st-button st-primary" onClick={() => edit()}><FiPlus />Add geofence</button>} />
    <SummaryCards loading={loading} active={kind !== "all" ? kind : status} onFilter={(value) => { if (["CIRCLE", "POLYGON"].includes(value)) { setKind(kind === value ? "all" : value); setStatus("all"); } else { setKind("all"); setStatus(status === value ? "all" : value); } }} cards={[
      { label: "Total geofences", value: loaded ? zones.length : null, accent: "blue", icon: "shield", filter: "all" },
      { label: "Active", value: loaded ? zones.filter((zone) => zone.active).length : null, accent: "green", icon: "activity", filter: "active" },
      { label: "Inactive", value: loaded ? zones.filter((zone) => !zone.active).length : null, accent: "violet", icon: "history", filter: "inactive" },
      { label: "Circles", value: loaded ? zones.filter((zone) => zone.geofenceType === "CIRCLE").length : null, accent: "teal", icon: "map-pin", filter: "CIRCLE" },
      { label: "Polygons / rectangles", value: loaded ? zones.filter((zone) => zone.geofenceType === "POLYGON").length : null, accent: "amber", icon: "map", filter: "POLYGON" },
    ]} />
    {error && !removing && <p role="alert" className="st-error">{error}</p>}
    <div className={styles.filters}>
      <label>Status<select value={status} onChange={(event) => setStatus(event.target.value)}><option value="all">All statuses</option><option value="active">Active</option><option value="inactive">Inactive</option></select></label>
      <label>Shape<select value={kind} onChange={(event) => setKind(event.target.value)}><option value="all">All shapes</option><option value="CIRCLE">Circle</option><option value="POLYGON">Polygon / rectangle</option></select></label>
    </div>
    <div className={styles.mapArea}>
      <ShapeMap outlines={outlines} draft={editor ? draft : undefined} onChange={editor ? setDraft : undefined} focus={focus} />
      {editor && <form onSubmit={save} className={styles.editor}>
        <header><h2>{editor.id ? "Edit geofence" : "Add geofence"}</h2><button type="button" className="st-icon-button" aria-label="Close editor" disabled={busy} onClick={() => setEditor(null)}><FiX /></button></header>
        <label>Name<input required maxLength={200} value={editor.name} onChange={(event) => setEditor({ ...editor, name: event.target.value })} /></label>
        <label>Drawing tool<select value={draft.kind} onChange={(event) => setDraft({ ...draft, kind: event.target.value as Outline["kind"], points: [] })}><option value="POLYGON">Polygon</option><option value="CIRCLE">Circle</option><option value="RECTANGLE">Rectangle</option></select></label>
        <p className={styles.hint}>{draft.kind === "CIRCLE" ? "Click a centre, then its edge. Drag the handles to adjust." : draft.kind === "RECTANGLE" ? "Click two opposite corners. Drag any vertex to adjust." : "Click to add vertices. Drag handles, click an edge midpoint to insert, or right-click a vertex to remove."}</p>
        <button type="button" className="st-button st-small" onClick={() => setDraft({ ...draft, points: [] })}>Clear drawing</button>
        {draft.kind === "CIRCLE" && <label>Radius (20–50,000 m)<input type="number" min={20} max={50000} required value={draft.radiusM} onChange={(event) => setDraft({ ...draft, radiusM: Number(event.target.value) })} /></label>}
        <label>Colour<input type="color" value={draft.color} onChange={(event) => setDraft({ ...draft, color: event.target.value })} /></label>
        <label>Severity<select value={editor.severity} onChange={(event) => setEditor({ ...editor, severity: event.target.value })}><option>LOW</option><option>MEDIUM</option><option>HIGH</option></select></label>
        <label>Location<input maxLength={500} value={editor.location} onChange={(event) => setEditor({ ...editor, location: event.target.value })} /></label>
        <label>Category<input maxLength={120} value={editor.category} onChange={(event) => setEditor({ ...editor, category: event.target.value })} /></label>
        <label><input type="checkbox" checked={editor.active} onChange={(event) => setEditor({ ...editor, active: event.target.checked })} />Active</label>
        <footer><button type="button" className="st-button" disabled={busy} onClick={() => setEditor(null)}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? "Saving…" : "Save geofence"}</button></footer>
      </form>}
    </div>
    <DataTable id="geofences" endpoint="/api/geofences" columns={columns} exportColumns={EXPORT_KEYS.map((key) => ({ key, label: key }))} refreshKey={revision} rowFilter={(row) => (status === "all" || row.active === (status === "active")) && (kind === "all" || row.geofenceType === kind)} onEdit={edit} onDelete={(row) => { setError(""); setRemoving(row as unknown as Zone); }} actions={<button className="st-button" onClick={() => setImporting(true)}><FiUpload />Import</button>} rowActions={(row) => [
      { label: "Show on map", onClick: () => setFocus(String(row.id)) },
      { label: "Show on live map", href: `/app/devices?geofence=${encodeURIComponent(String(row.id))}` },
      { label: "Duplicate", onClick: () => edit(row, true) },
      { label: row.active ? "Deactivate" : "Activate", onClick: () => { void geoRequest(`/api/geofences/${row.id}`, "PATCH", { active: !row.active }).then(() => setRevision((value) => value + 1)).catch((failure) => setError(failure.message)); } },
    ]} />
    <ConfirmDialog open={!!removing} title="Delete geofence" message={`Delete ${removing?.name ?? "this geofence"}? Its enter/exit alerts will stop.`} confirmLabel="Delete geofence" busy={busy} error={error} onConfirm={() => void remove()} onClose={() => { if (!busy) { setRemoving(null); setError(""); } }} />
    {importing && <ImportDialog title="Import geofences" noun="geofences" columns={EXPORT_KEYS} requiredColumn="name" sample='Depot,CIRCLE,LOW,,6.5244,3.3792,500,#2563eb,true,Depot,warehouse,' onClose={() => setImporting(false)} onImported={() => setRevision((value) => value + 1)} importRows={async (rows) => {
      const failed: { row: number; imei: string; message: string }[] = []; let created = 0;
      for (let i = 0; i < rows.length; i++) { const row = rows[i]; try {
        if (row.active && !["true", "false"].includes(row.active.toLowerCase())) throw new Error("Active must be true or false.");
        await geoRequest("/api/geofences", "POST", { ...row, centerLat: row.centerLat ? Number(row.centerLat) : null, centerLng: row.centerLng ? Number(row.centerLng) : null, radiusM: row.radiusM ? Number(row.radiusM) : null, severity: row.severity || "LOW", active: (row.active ?? "").toLowerCase() !== "false", color: row.color || null }); created++;
      } catch (failure) { failed.push({ row: i + 2, imei: row.name, message: (failure as Error).message }); } }
      return { created, failed };
    }} />}
  </div>;
}
