"use client";
import { useEffect, useState, use } from "react";
import dynamic from "next/dynamic";
const Map = dynamic(() => import("@/components/MapboxMap"), { ssr: false });
type Position = { latitude: number | null; longitude: number | null; recordedAt: string | null; expiresAt: string };
export default function SharedLocation({ params }: { params: Promise<{ token: string }> }) {
  const { token } = use(params); const [position, setPosition] = useState<Position | null>(null), [error, setError] = useState("");
  useEffect(() => {
    let active = true, timer: ReturnType<typeof setTimeout>;
    const controller = new AbortController();
    const load = async () => {
      try { const response = await fetch(`/api/public/location-shares/${encodeURIComponent(token)}`, { cache: "no-store", signal: controller.signal }); const body = await response.json(); if (!active) return; if (!response.ok) { setPosition(null); setError(body?.message ?? "Link unavailable"); if ([404, 410].includes(response.status)) return; } else { setPosition(body); setError(""); } }
      catch { if (!active) return; setPosition(null); setError("Location temporarily unavailable. Retrying…"); }
      if (active) timer = setTimeout(() => void load(), 15000);
    };
    void load(); return () => { active = false; controller.abort(); clearTimeout(timer); };
  }, [token]);
  useEffect(() => { if (!position) return; const timer = setInterval(() => { if (Date.now() >= new Date(position.expiresAt).getTime()) { setPosition(null); setError("Link expired or unavailable"); } }, 1000); return () => clearInterval(timer); }, [position]);
  const hasPosition = position?.latitude != null && position?.longitude != null;
  return <main style={{ display: "grid", gridTemplateRows: "auto 1fr", height: "100dvh" }}><header style={{ padding: 20 }}><h1>Shared live location</h1>{error ? <p role="alert">{error}</p> : <p>{hasPosition ? `Last position: ${new Date(position!.recordedAt!).toLocaleString()} · Link expires ${new Date(position!.expiresAt).toLocaleString()}` : "Waiting for a vehicle position…"}</p>}</header>{hasPosition && <Map markers={[{ id: "shared", lat: position!.latitude!, lng: position!.longitude!, color: "#2563eb", pulsing: false, popupHtml: "" }]} followId="shared" center={[position!.longitude!, position!.latitude!]} zoom={15} />}</main>;
}
