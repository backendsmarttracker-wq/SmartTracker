"use client";
import Image from "next/image";
import { useEffect, useState } from "react";
type Evidence = { id: string; title: string; contentType: string; size: number; sha256: string; capturedAt: string | null; expiresAt: string };
export default function EvidencePage() {
  const [result, setResult] = useState<{ data?: Evidence; error?: string }>({});
  useEffect(() => {
    const controller = new AbortController();
    void (async () => {
      const params = new URLSearchParams(window.location.hash.slice(1)), id = params.get("id"), token = params.get("token");
      if (!id || !/^[0-9a-f-]{36}$/i.test(id)) throw new Error("Open the complete evidence link supplied by your fleet administrator.");
      const base = `/api/video/public-evidence/${id}`;
      if (token) {
        const access = await fetch(`${base}/access`, { method: "POST", headers: { "X-Evidence-Token": token }, signal: controller.signal, cache: "no-store" });
        if (!access.ok) throw new Error("This evidence link expired, was revoked or is unavailable.");
        window.history.replaceState(null, "", `/evidence#id=${id}`);
      }
      const response = await fetch(base, { signal: controller.signal, cache: "no-store" });
      if (!response.ok) throw new Error("This evidence link expired, was revoked or is unavailable.");
      setResult({ data: await response.json() as Evidence });
    })().catch(error => { if (!controller.signal.aborted) setResult({ error: error instanceof Error ? error.message : "Shared evidence is unavailable." }); });
    return () => controller.abort();
  }, []);
  const data = result.data;
  return <main className="min-h-screen bg-slate-100 p-4 sm:p-8"><section className="mx-auto max-w-4xl rounded-2xl bg-white p-5 shadow-sm sm:p-8"><p className="text-xs font-semibold uppercase tracking-wide text-slate-500">Smart Tracker · Shared evidence</p>{result.error ? <p role="alert" className="mt-5 text-sm text-red-700">{result.error}</p> : !data ? <p role="status" className="mt-5 text-sm">Opening evidence…</p> : <><h1 className="mt-3 text-xl font-bold text-slate-900">{data.title}</h1><p className="my-4 text-sm text-slate-600">Access expires {new Date(data.expiresAt).toLocaleString()}. Access remains subject to the owner’s permissions and evidence availability.</p>{data.contentType === "video/mp4" ? <video className="w-full rounded-xl bg-black" controls playsInline preload="metadata" src={`/api/video/public-evidence/${data.id}/file`} /> : <Image unoptimized width={960} height={540} alt={data.title} className="max-h-[70vh] w-full rounded-xl object-contain" src={`/api/video/public-evidence/${data.id}/file`} />}<dl className="mt-5 space-y-2 text-xs text-slate-600"><div><dt className="font-semibold">Captured</dt><dd>{data.capturedAt ? new Date(data.capturedAt).toLocaleString() : "Capture time unavailable"}</dd></div><div><dt className="font-semibold">SHA-256</dt><dd className="break-all font-mono">{data.sha256}</dd></div></dl></>}</section></main>;
}
