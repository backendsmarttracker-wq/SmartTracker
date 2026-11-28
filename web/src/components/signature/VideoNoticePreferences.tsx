"use client";
import { useEffect, useState } from "react";
import { videoApi, videoError } from "./videoShared";
export default function VideoNoticePreferences() {
  const [value, setValue] = useState<{ notice: boolean; sound: boolean } | null>(null), [busy, setBusy] = useState(false), [error, setError] = useState("");
  useEffect(() => { const controller = new AbortController(); void videoApi<{ notice: boolean; sound: boolean }>("/api/video/hub/preferences", { signal: controller.signal }).then(setValue).catch(cause => { if (!controller.signal.aborted) setError(videoError(cause)); }); return () => controller.abort(); }, []);
  async function save(next: { notice: boolean; sound: boolean }) { setBusy(true); setError(""); try { setValue(await videoApi("/api/video/hub/preferences", { method: "PUT", body: JSON.stringify(next) })); window.dispatchEvent(new Event("st:video-preferences")); } catch (cause) { setError(videoError(cause)); } finally { setBusy(false); } }
  return <div className="mb-3 flex flex-wrap items-center gap-4 text-xs text-[var(--st-muted)]" aria-label="Personal video notifications">{value && <><label className="flex items-center gap-2"><input type="checkbox" checked={value.notice} disabled={busy} onChange={event => void save({ ...value, notice: event.target.checked })} />Video desktop notices</label><label className="flex items-center gap-2"><input type="checkbox" checked={value.sound} disabled={busy} onChange={event => void save({ ...value, sound: event.target.checked })} />Video alert sound</label></>}{error && <span role="alert">{error}</span>}</div>;
}
