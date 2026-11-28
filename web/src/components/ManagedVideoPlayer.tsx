"use client";

import Hls from "hls.js";
import { useEffect, useRef, useState } from "react";
import { ManagedVideoSession, type ManagedVideoView } from "@/lib/managedVideoSession";
import { FiCamera, FiPlay, FiRefreshCw, FiSquare } from "react-icons/fi";

const sessions = new ManagedVideoSession();
type Camera = { id: string; name: string; online: boolean; maxVideoChannels?: number | null };
type Recording = { id: string; channel: number; start: string; end: string };

export default function ManagedVideoPlayer({ camera, autoStart = false, recording }: { camera: Camera; autoStart?: boolean; recording?: Recording }) {
  const [requested, setRequested] = useState(autoStart), [channel, setChannel] = useState(recording?.channel ?? 1), [quality, setQuality] = useState<"SD" | "HD">("SD");
  const [attempt, setAttempt] = useState(0);
  return <ManagedVideoFeed key={`${camera.id}:${camera.online}:${requested}:${channel}:${quality}:${attempt}`} camera={camera} recording={recording} requested={requested} channel={channel} quality={quality} onChannel={setChannel} onQuality={setQuality} onStart={() => { setRequested(true); setAttempt(value => value + 1); }} onStop={() => setRequested(false)} onRetry={() => setAttempt(value => value + 1)} />;
}

function ManagedVideoFeed({ camera, recording, requested, channel, quality, onChannel, onQuality, onStart, onStop, onRetry }: {
  camera: Camera; recording?: Recording; requested: boolean; channel: number; quality: "SD" | "HD";
  onChannel: (channel: number) => void; onQuality: (quality: "SD" | "HD") => void;
  onStart: () => void; onStop: () => void; onRetry: () => void;
}) {
  const video = useRef<HTMLVideoElement>(null), grant = useRef<ManagedVideoView | null>(null);
  const [view, setView] = useState<ManagedVideoView | null>(null);
  const [phase, setPhase] = useState(requested && camera.online ? "Starting camera…" : "Ready"), [error, setError] = useState("");
  useEffect(() => {
    if (!requested || !camera.online) return;
    const close = sessions.open(camera.id, channel, quality, next => {
      grant.current = next; setView(next);
      if (next.state === "RECOVERING") setPhase("Recovering camera video…");
      if (next.state === "PAUSED") setPhase("Recording paused");
      if (next.state === "COMPLETED") setPhase("Recording playback completed");
    }, cause => { setError(cause.message); setPhase("Video unavailable"); }, recording?.id);
    const leaving = () => close(); window.addEventListener("pagehide", leaving);
    return () => { window.removeEventListener("pagehide", leaving); close(); grant.current = null; };
  }, [camera.id, camera.online, channel, quality, requested, recording?.id]);

  const viewer = view?.id;
  useEffect(() => {
    const element = video.current;
    if (!viewer || !element) return;
    let disposed = false, peer: RTCPeerConnection | undefined, hls: Hls | undefined, resource: string | null = null;
    let retries = 0, lastFrame = Date.now(), lastTime = -1, mode: "webrtc" | "hls" = "webrtc", nativeToken = "";
    const timers = new Set<ReturnType<typeof setTimeout>>();
    const later = (operation: () => void, delay: number) => { const timer = setTimeout(() => { timers.delete(timer); if (!disposed) operation(); }, delay); timers.add(timer); };
    const mediaUrl = (path: string) => `/api/video/live/${encodeURIComponent(viewer)}/${path}?token=${encodeURIComponent(grant.current?.token ?? "")}`;
    const freshUrl = (url: string) => { const target = new URL(url, window.location.origin); target.searchParams.set("token", grant.current?.token ?? ""); return target.toString(); };
    const closePeer = () => { peer?.close(); peer = undefined; if (resource) { void fetch(freshUrl(resource), { method: "DELETE", keepalive: true }).catch(() => {}); resource = null; } element.srcObject = null; };
    const play = () => { void element.play().catch(() => { if (!disposed) setError("Tap play to watch live video."); }); };
    const playing = () => { if (!disposed) { lastFrame = Date.now(); setPhase(recording ? "Recorded video" : mode === "webrtc" ? "Live" : "Live · compatible mode"); setError(""); } };
    const reload = () => {
      if (disposed || grant.current?.state === "PAUSED" || grant.current?.state === "COMPLETED") return;
      if (++retries > 3) { setError("Video is not progressing. Check the camera connection, then retry."); setPhase("Video unavailable"); return; }
      setPhase("Recovering video…"); lastFrame = Date.now();
      if (hls) hls.loadSource(mediaUrl("hls/index.m3u8"));
      else { nativeToken = grant.current?.token ?? ""; element.src = mediaUrl("hls/index.m3u8"); element.load(); play(); }
    };
    const fallback = () => {
      if (disposed || mode === "hls") return;
      mode = "hls"; closePeer(); setPhase("Connecting compatible video…"); lastFrame = Date.now();
      if (Hls.isSupported()) {
        hls = new Hls({ liveSyncDurationCount: 2, maxBufferLength: 10, backBufferLength: 5, xhrSetup: (xhr, url) => { xhr.open("GET", freshUrl(url)); } });
        hls.attachMedia(element); hls.loadSource(mediaUrl("hls/index.m3u8")); hls.on(Hls.Events.MANIFEST_PARSED, play);
        hls.on(Hls.Events.ERROR, (_event, data) => {
          if (!data.fatal || disposed) return;
          if (data.response?.code === 401 || data.response?.code === 403) { setError("Your video access changed. Refresh the camera or sign in again."); setPhase("Video unavailable"); hls?.destroy(); hls = undefined; return; }
          later(reload, 2000);
        });
      } else if (element.canPlayType("application/vnd.apple.mpegurl")) { nativeToken = grant.current?.token ?? ""; element.src = mediaUrl("hls/index.m3u8"); element.load(); play(); }
      else { setError("This browser cannot play live video. Use a current version of Chrome or Safari."); setPhase("Video unavailable"); }
    };
    const failed = () => { if (mode === "webrtc") fallback(); else later(reload, 2000); };
    element.addEventListener("playing", playing); element.addEventListener("error", failed);
    const negotiate = async () => {
      try {
        // A sent recorder command does not mean its media publisher is ready yet.
        const readyUntil = Date.now() + 15000;
        while (!disposed && grant.current?.state !== "PLAYING" && Date.now() < readyUntil) await new Promise(resolve => setTimeout(resolve, 200));
        if (disposed) return;
        if (grant.current?.state !== "PLAYING") { fallback(); return; }
        if (typeof RTCPeerConnection === "undefined") { fallback(); return; }
        peer = new RTCPeerConnection({ iceServers: [] }); const connection = peer;
        connection.addTransceiver("video", { direction: "recvonly" });
        connection.ontrack = event => { if (!disposed && mode === "webrtc") { element.srcObject = event.streams[0] ?? new MediaStream([event.track]); play(); } };
        connection.onconnectionstatechange = () => { if (!disposed && ["failed", "disconnected"].includes(connection.connectionState)) later(fallback, 2000); };
        await connection.setLocalDescription(await connection.createOffer());
        const until = Date.now() + 3000;
        while (!disposed && connection.iceGatheringState !== "complete" && Date.now() < until) await new Promise(resolve => setTimeout(resolve, 50));
        if (disposed || mode !== "webrtc") return;
        const response = await fetch(mediaUrl("whep"), { method: "POST", headers: { "content-type": "application/sdp" }, body: connection.localDescription?.sdp, signal: AbortSignal.timeout(7000) });
        const location = response.headers.get("location");
        if (disposed || mode !== "webrtc") { if (location?.startsWith(`/api/video/live/${viewer}/whep/`)) void fetch(freshUrl(location), { method: "DELETE", keepalive: true }).catch(() => {}); return; }
        if (!response.ok || !location?.startsWith(`/api/video/live/${viewer}/whep/`)) throw new Error("WebRTC negotiation unavailable");
        resource = location; await connection.setRemoteDescription({ type: "answer", sdp: await response.text() }); later(() => { if (element.readyState < 2) fallback(); }, 8000);
      } catch { if (!disposed) fallback(); }
    };
    void negotiate();
    const watch = setInterval(() => {
      if (disposed || grant.current?.state === "PAUSED" || grant.current?.state === "COMPLETED") return;
      if (!element.paused && element.currentTime !== lastTime) { lastTime = element.currentTime; lastFrame = Date.now(); }
      if (element.paused && element.readyState >= 2) return;
      if (Date.now() - lastFrame > 15000) { if (mode === "webrtc") fallback(); else if (retries <= 3) reload(); }
      // Native HLS cannot intercept segment requests to renew the signed grant.
      if (mode === "hls" && !hls && nativeToken && Number(nativeToken.split(".")[0]) * 1000 - Date.now() < 45000 && nativeToken !== grant.current?.token) { nativeToken = grant.current?.token ?? ""; element.src = mediaUrl("hls/index.m3u8"); element.load(); play(); }
    }, 3000);
    return () => { disposed = true; clearInterval(watch); timers.forEach(clearTimeout); closePeer(); hls?.destroy(); element.removeEventListener("playing", playing); element.removeEventListener("error", failed); element.pause(); element.removeAttribute("src"); element.load(); };
  }, [viewer, recording]);

  const channels = Math.min(32, Math.max(1, camera.maxVideoChannels ?? 2));
  return <section className="overflow-hidden rounded-xl border border-[var(--st-line,#d9e3e5)] bg-[#111718] text-white">
    <header className="flex flex-wrap items-center justify-between gap-3 border-b border-white/10 p-3">
      <span role="status" className="text-xs font-semibold">{camera.online ? phase : "Camera offline"}</span>
      <div className="flex flex-wrap items-center gap-2">
        <label className="text-xs">Channel <select aria-label="Camera channel" disabled={!!recording} value={channel} onChange={event => onChannel(Number(event.target.value))} className="ml-1 min-h-10 rounded-md border border-white/20 bg-[#1b292b] px-2">{Array.from({ length: channels }, (_, index) => <option key={index} value={index + 1}>{index + 1}</option>)}</select></label>
        <label className="text-xs">Quality <select aria-label="Video quality" value={quality} onChange={event => onQuality(event.target.value as "SD" | "HD")} className="ml-1 min-h-10 rounded-md border border-white/20 bg-[#1b292b] px-2"><option value="SD">SD · less data</option><option value="HD">HD</option></select></label>
      </div>
    </header>
    <div className="relative aspect-video bg-black"><video ref={video} controls autoPlay muted playsInline aria-label={`${camera.name}, channel ${channel} live video`} className="h-full w-full object-contain" />{!view && <div className="pointer-events-none absolute inset-0 grid place-items-center p-4 text-center"><div><FiCamera className="mx-auto mb-3 text-3xl text-[#55bcb4]" /><p className="text-sm">{!camera.online ? "Camera is not connected" : requested ? "Connecting to camera…" : "Ready to watch live video"}</p></div></div>}</div>
    {error && <p role="alert" className="px-3 pt-3 text-sm text-amber-200">{error}</p>}
    <footer className="flex flex-wrap gap-2 p-3"><button type="button" disabled={!camera.online} onClick={onStart} className="inline-flex min-h-11 items-center gap-2 rounded-lg bg-[#27837d] px-4 text-xs font-bold disabled:opacity-50"><FiPlay />{requested ? "Reconnect" : recording ? "Play recording" : "Watch live"}</button><button type="button" onClick={onStop} className="inline-flex min-h-11 items-center gap-2 rounded-lg bg-white/10 px-4 text-xs font-bold"><FiSquare />Stop</button><button type="button" onClick={onRetry} aria-label="Retry video" className="inline-flex min-h-11 items-center gap-2 rounded-lg bg-white/10 px-4 text-xs font-bold"><FiRefreshCw />Retry</button></footer>
    {recording && viewer && <RecordingControls viewer={viewer} recording={recording} paused={view?.state === "PAUSED"} />}
  </section>;
}
function RecordingControls({ viewer, recording, paused }: { viewer: string; recording: Recording; paused: boolean }) {
  const [seek, setSeek] = useState(recording.start.slice(0, 19)), [busy, setBusy] = useState(false), [error, setError] = useState("");
  async function control(action: string) { setBusy(true); setError(""); try { const response = await fetch(`/api/video/playback/${viewer}/control`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ action, ...(action === "seek" ? { seekTime: seek + "Z" } : {}) }) }); const body = await response.json(); if (!response.ok) throw new Error(body.message || "Playback control unavailable"); } catch (cause) { setError(cause instanceof Error ? cause.message : "Playback control failed"); } finally { setBusy(false); } }
  return <div className="flex flex-wrap items-center gap-3 border-t border-white/10 p-3 text-xs"><button className="min-h-10 rounded-lg bg-white/10 px-3" disabled={busy} onClick={() => void control(paused ? "resume" : "pause")}>{paused ? "Resume recording" : "Pause recorder"}</button><label>Seek (UTC) <input className="min-h-10 rounded bg-white/10 px-2" type="datetime-local" step="1" value={seek} min={recording.start.slice(0, 19)} max={recording.end.slice(0, 19)} onChange={event => setSeek(event.target.value)} /></label><button className="min-h-10 rounded-lg bg-white/10 px-3" disabled={busy} onClick={() => void control("seek")}>Seek</button>{error && <span role="alert" className="text-amber-200">{error}</span>}</div>;
}
