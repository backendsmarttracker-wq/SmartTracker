"use client";

import { useState } from "react";
import { FiDownload, FiX } from "react-icons/fi";

export const ROUTE_FORMATS = [
  { format: "pdf", label: "Trip report", detail: "PDF summary, trips and route sketch" },
  { format: "trips-csv", label: "Trips (Excel)", detail: "One row per trip: times, distance, speeds, idle" },
  { format: "csv", label: "All positions (Excel)", detail: "Every recorded GPS point, full resolution" },
  { format: "kml", label: "Google Earth", detail: "KML route coloured by speed, with stops" },
  { format: "gpx", label: "GPS track", detail: "GPX for mapping and navigation tools" },
] as const;

export type RouteFormat = (typeof ROUTE_FORMATS)[number]["format"];

/** Query string for a full-resolution route download; the browser's timezone sets the report's local times. */
export function routeExportQuery(input: { deviceId: string; from: string; to: string; format: RouteFormat; scope?: string[] | null; timezone?: string }) {
  const params = new URLSearchParams({
    deviceId: input.deviceId,
    from: new Date(input.from).toISOString(),
    to: new Date(input.to).toISOString(),
    format: input.format,
    timezone: input.timezone || Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC",
  });
  input.scope?.forEach((id) => params.append("organisationId", id));
  return params.toString();
}

function fileName(disposition: string | null, fallback: string) {
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(disposition ?? "");
  return match ? decodeURIComponent(match[1]) : fallback;
}

export default function RouteDownloads({ deviceId, from, to, scope, onClose }: { deviceId: string; from: string; to: string; scope?: string[] | null; onClose: () => void }) {
  const [busy, setBusy] = useState<RouteFormat | null>(null);
  const [error, setError] = useState("");
  async function download(format: RouteFormat) {
    setBusy(format);
    setError("");
    try {
      const response = await fetch(`/api/playback/export?${routeExportQuery({ deviceId, from, to, format, scope })}`, { cache: "no-store" });
      if (!response.ok) {
        const body = await response.json().catch(() => null);
        throw new Error(body?.message || "The download could not be prepared.");
      }
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = fileName(response.headers.get("Content-Disposition"), `route.${format === "trips-csv" ? "csv" : format}`);
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "The download could not be prepared.");
    } finally {
      setBusy(null);
    }
  }
  return (
    <section className="st-card st-card-body" aria-label="Download route" style={{ margin: "8px 12px" }}>
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
        <strong><FiDownload aria-hidden style={{ verticalAlign: "-2px", marginRight: 6 }} />Download this period</strong>
        <button type="button" className="st-icon-button" aria-label="Close downloads" onClick={onClose}><FiX /></button>
      </div>
      <div style={{ display: "grid", gap: 6, marginTop: 8 }}>
        {ROUTE_FORMATS.map((item) => (
          <button key={item.format} type="button" className="st-button" disabled={busy !== null} aria-busy={busy === item.format}
            onClick={() => void download(item.format)} style={{ display: "flex", flexDirection: "column", alignItems: "flex-start", textAlign: "left", height: "auto", padding: "8px 10px" }}>
            <span style={{ fontWeight: 600 }}>{busy === item.format ? "Preparing…" : item.label}</span>
            <small className="st-muted">{item.detail}</small>
          </button>
        ))}
      </div>
      {error && <p className="st-error" role="alert" style={{ marginTop: 8 }}>{error}</p>}
    </section>
  );
}
