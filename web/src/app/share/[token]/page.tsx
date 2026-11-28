"use client";
import { useEffect, useState, use } from "react";
import dynamic from "next/dynamic";
const Map = dynamic(() => import("@/components/MapboxMap"), { ssr: false });

type Position = {
  latitude: number | null; longitude: number | null; recordedAt: string | null; expiresAt: string;
  state?: "ACTIVE" | "SCHEDULED"; shareType?: "LIVE" | "SNAPSHOT"; startsAt?: string | null;
  vehicleName?: string | null; plate?: string | null; speedKph?: number | null; headingDeg?: number | null;
  moving?: boolean | null; ignition?: boolean | null; address?: string | null; label?: string | null;
};

function ago(iso: string | null, now: number) {
  if (!iso) return "";
  const seconds = Math.max(0, Math.round((now - new Date(iso).getTime()) / 1000));
  if (seconds < 60) return "just now";
  if (seconds < 3600) return `${Math.round(seconds / 60)} min ago`;
  if (seconds < 86400) return `${Math.round(seconds / 3600)} h ago`;
  return new Date(iso).toLocaleString();
}

export default function SharedLocation({ params }: { params: Promise<{ token: string }> }) {
  const { token } = use(params);
  const [position, setPosition] = useState<Position | null>(null), [error, setError] = useState(""), [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    let active = true, timer: ReturnType<typeof setTimeout>;
    const controller = new AbortController();
    const load = async () => {
      let refresh = true;
      try {
        const response = await fetch(`/api/public/location-shares/${encodeURIComponent(token)}`, { cache: "no-store", signal: controller.signal });
        const body = await response.json(); if (!active) return;
        if (!response.ok) { setPosition(null); setError(body?.message ?? "Link unavailable"); if ([404, 410].includes(response.status)) refresh = false; }
        else { setPosition(body); setError(""); if (body?.shareType === "SNAPSHOT") refresh = false; }
      } catch { if (!active) return; setPosition(null); setError("Location temporarily unavailable. Retrying…"); }
      if (active && refresh) timer = setTimeout(() => void load(), 15000);
    };
    void load(); return () => { active = false; controller.abort(); clearTimeout(timer); };
  }, [token]);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 1000); return () => clearInterval(timer); }, []);
  const expired = position && now >= new Date(position.expiresAt).getTime();
  const shown = expired ? null : position;
  const hasPosition = shown?.latitude != null && shown?.longitude != null;
  const title = shown?.label || [shown?.vehicleName, shown?.plate].filter(Boolean).join(" · ") || "Shared vehicle location";
  const status = shown?.shareType === "SNAPSHOT" ? "Snapshot" : shown?.moving ? "Moving" : shown?.ignition ? "Stopped, engine on" : "Parked";
  const tone = shown?.shareType === "SNAPSHOT" ? "#475569" : shown?.moving ? "#15803d" : "#b45309";
  const card: React.CSSProperties = { background: "var(--st-surface,#fff)", color: "var(--st-ink,#0f172a)", borderRadius: 14, boxShadow: "0 8px 30px rgba(15,23,42,.18)", padding: "14px 16px", maxWidth: 440, width: "calc(100% - 32px)" };
  return <main style={{ position: "relative", height: "100dvh", background: "#e5e7eb" }}>
    {hasPosition && <Map markers={[{ id: "shared", lat: shown!.latitude!, lng: shown!.longitude!, color: tone, pulsing: !!shown?.moving, popupHtml: "" }]} followId="shared" center={[shown!.longitude!, shown!.latitude!]} zoom={15} />}
    <section style={{ ...card, position: "absolute", left: 16, top: 16, zIndex: 10 }} aria-live="polite">
      <div style={{ display: "flex", justifyContent: "space-between", gap: 12, alignItems: "flex-start" }}>
        <div><small style={{ color: "#64748b", fontWeight: 600, letterSpacing: ".04em", textTransform: "uppercase" }}>{shown?.shareType === "SNAPSHOT" ? "Shared position" : "Live location"}</small><h1 style={{ margin: "2px 0 0", fontSize: 18, lineHeight: 1.3 }}>{title}</h1></div>
        {shown?.state === "ACTIVE" && hasPosition && <span style={{ background: tone, color: "#fff", borderRadius: 999, padding: "3px 10px", fontSize: 12, fontWeight: 600, whiteSpace: "nowrap" }}>{status}</span>}
      </div>
      {error || expired ? <p role="alert" style={{ margin: "10px 0 0" }}>{expired ? "This link has expired." : error}</p>
        : !shown ? <p style={{ margin: "10px 0 0" }}>Loading…</p>
        : shown.state === "SCHEDULED" ? <p style={{ margin: "10px 0 0" }}>Sharing starts {shown.startsAt ? new Date(shown.startsAt).toLocaleString() : "soon"}. This page updates by itself.</p>
        : !hasPosition ? <p style={{ margin: "10px 0 0" }}>Waiting for the vehicle&apos;s first position…</p>
        : <dl style={{ display: "grid", gridTemplateColumns: "auto 1fr", gap: "4px 12px", margin: "10px 0 0", fontSize: 14 }}>
          {shown.address && <><dt style={{ color: "#64748b" }}>Near</dt><dd style={{ margin: 0 }}>{shown.address}</dd></>}
          {shown.speedKph != null && shown.shareType !== "SNAPSHOT" && <><dt style={{ color: "#64748b" }}>Speed</dt><dd style={{ margin: 0 }}>{Math.round(shown.speedKph)} km/h</dd></>}
          <dt style={{ color: "#64748b" }}>Updated</dt><dd style={{ margin: 0 }}>{ago(shown.recordedAt, now)}</dd>
          <dt style={{ color: "#64748b" }}>Link ends</dt><dd style={{ margin: 0 }}>{new Date(shown.expiresAt).toLocaleString()}</dd>
        </dl>}
      {hasPosition && <a style={{ display: "inline-block", marginTop: 10, fontWeight: 600, color: "#2563eb" }} href={`https://www.google.com/maps/dir/?api=1&destination=${shown!.latitude},${shown!.longitude}`} target="_blank" rel="noopener noreferrer">Directions in Google Maps</a>}
    </section>
  </main>;
}
