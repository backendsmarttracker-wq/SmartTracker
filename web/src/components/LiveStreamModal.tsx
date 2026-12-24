"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { FiRefreshCw, FiX } from "react-icons/fi";
import DashcamLiveStream, { type StreamCamera } from "@/components/DashcamLiveStream";

type Camera = StreamCamera & { lastSeenAt?: string | null };
export default function LiveStreamModal({ deviceId, name, onClose }: { deviceId: string; name: string; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [camera, setCamera] = useState<Camera | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    const previousFocus = document.activeElement;
    const previousOverflow = document.body.style.overflow;
    dialog.current?.showModal();
    document.body.style.overflow = "hidden";
    const element = dialog.current;
    return () => { element?.close(); document.body.style.overflow = previousOverflow; if (previousFocus instanceof HTMLElement && previousFocus.isConnected) previousFocus.focus(); };
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      setLoading(true); setError(""); setCamera(null);
      try {
        const response = await fetch("/api/dashcams", { cache: "no-store", signal: controller.signal });
        if (!response.ok) throw new Error(response.status === 401 ? "Your session expired. Sign in again to view live video." : "Could not load camera status. Please retry.");
        const rows: Camera[] = await response.json();
        if (!Array.isArray(rows)) throw new Error("Camera status is unavailable.");
        const assigned = rows.find(item => String(item.id) === deviceId);
        if (!assigned) throw new Error("No live camera is assigned to this vehicle.");
        if (!controller.signal.aborted) setCamera(assigned);
      } catch (cause) {
        if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : "Could not load the camera.");
      } finally { if (!controller.signal.aborted) setLoading(false); }
    }
    void load();
    return () => controller.abort();
  }, [deviceId, refresh]);
  return <dialog ref={dialog} aria-labelledby="live-stream-title" onCancel={event => { event.preventDefault(); onClose(); }} onClick={event => { if (event.target === event.currentTarget) onClose(); }} className="st-dialog st-native-dialog st-modal-xl">
      <header><div><h2 id="live-stream-title">Live stream</h2><p className="m-0 break-words text-xs text-[var(--st-muted,#596b83)]">{name}</p></div><button type="button" autoFocus onClick={onClose} aria-label="Close live stream" className="st-icon-button"><FiX /></button></header>
      <div className="st-dialog-body">
      {loading && <div role="status" className="grid aspect-video place-items-center rounded-lg bg-[#111718] text-sm text-white">Connecting to camera…</div>}
      {error && <div role="alert" className="rounded-lg border border-[color-mix(in_srgb,var(--st-amber,#9a5405)_35%,transparent)] bg-[color-mix(in_srgb,var(--st-amber,#9a5405)_10%,transparent)] p-5 text-sm text-[var(--st-amber,#9a5405)]">{error}</div>}
      {camera && <DashcamLiveStream key={`${camera.id}-${refresh}`} camera={camera} autoStart />}
      </div>
      <footer>
        {!loading && <button type="button" onClick={() => setRefresh(value => value + 1)} className="st-button"><FiRefreshCw />Refresh camera status</button>}
        <Link href={`/app/cctv/tools?deviceId=${encodeURIComponent(deviceId)}`} className="st-button st-primary">Camera tools and recordings</Link>
      </footer>
  </dialog>;
}
