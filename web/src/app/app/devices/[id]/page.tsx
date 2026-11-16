"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { canManageDevices } from "@/components/signature/access";
import { clearScopedReads } from "@/lib/scopedReadCache";

type Device = {
  id: string;
  imei: string;
  name: string;
  createdAt?: string;
};

type Telemetry = {
  speed?: number | null;
  speedKph?: number | null;
  ignition?: boolean | null;
  timestamp?: string | null;
  receivedAt?: string | null;
  batteryVoltage?: number | null;
  latitude?: number | null;
  longitude?: number | null;
} | null;

async function messageFrom(response: Response, fallback: string) {
  const data = (await response.json().catch(() => null)) as { message?: string } | null;
  return data?.message ?? fallback;
}

export default function DeviceDetailPage() {
  const { id: rawId } = useParams<{ id: string }>();
  const id = String(rawId ?? "");
  const router = useRouter();
  const { account } = useWorkspace();
  const canManage = canManageDevices(account);
  const [device, setDevice] = useState<Device | null>(null);
  const [telem, setTelem] = useState<Telemetry>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [name, setName] = useState("");
  const [isSaving, setIsSaving] = useState(false);
  const [archiveOpen, setArchiveOpen] = useState(false);
  const [isArchiving, setIsArchiving] = useState(false);
  const [archiveError, setArchiveError] = useState("");

  const load = useCallback(async () => {
    setLoadError("");
    setIsLoading(true);
    try {
      const resp = await fetch(`/api/devices/${encodeURIComponent(id)}`, { cache: "no-store" });
      if (!resp.ok) {
        setLoadError(await messageFrom(resp, "The vehicle could not be loaded."));
        setDevice(null);
        return;
      }
      const d = (await resp.json()) as Device;
      setDevice(d);
      setName(d.name ?? "");
      const tr = await fetch(`/api/telemetry?type=latest&deviceId=${encodeURIComponent(id)}`).catch(() => null);
      if (tr?.ok) setTelem(await tr.json().catch(() => null));
    } catch {
      setLoadError("The vehicle could not be loaded.");
      setDevice(null);
    } finally {
      setIsLoading(false);
    }
  }, [id]);

  async function save(event: FormEvent) {
    event.preventDefault();
    const trimmed = name.trim();
    if (!trimmed) {
      setError("Name is required.");
      return;
    }
    setError("");
    setNotice("");
    setIsSaving(true);
    try {
      const resp = await fetch(`/api/devices/${encodeURIComponent(id)}`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ name: trimmed, imei: device?.imei }),
      });
      if (!resp.ok) {
        setError(await messageFrom(resp, "The vehicle could not be updated."));
        return;
      }
      clearScopedReads();
      setNotice("Vehicle saved.");
      await load();
    } catch {
      setError("The vehicle could not be updated.");
    } finally {
      setIsSaving(false);
    }
  }

  async function archive() {
    if (isArchiving) return;
    setArchiveError("");
    setIsArchiving(true);
    try {
      const resp = await fetch(`/api/devices/${encodeURIComponent(id)}`, { method: "DELETE" });
      if (!resp.ok) {
        setArchiveError(await messageFrom(resp, "The vehicle could not be archived."));
        return;
      }
      clearScopedReads();
      setArchiveOpen(false);
      router.replace("/app/devices");
      router.refresh();
    } catch {
      setArchiveError("The vehicle could not be archived.");
    } finally {
      setIsArchiving(false);
    }
  }

  useEffect(() => {
    const initial = window.setTimeout(() => { void load(); }, 0);
    return () => window.clearTimeout(initial);
  }, [load]);

  const speed = telem?.speedKph ?? telem?.speed;
  const lastUpdate = telem?.receivedAt ?? telem?.timestamp;

  return (
    <div>
      <Link href="/app/devices" className="st-link">Back to live map</Link>
      {isLoading ? (
        <p role="status" className="st-muted">Loading vehicle…</p>
      ) : loadError ? (
        <section className="st-card" style={{ marginTop: 16 }}>
          <div className="st-card-body">
            <p className="st-error" role="alert">{loadError}</p>
            <button type="button" className="st-button" onClick={() => void load()}>Retry</button>
          </div>
        </section>
      ) : device ? (
        <>
          <section className="st-card" style={{ marginTop: 16 }}>
            <div className="st-card-head"><h1 style={{ fontSize: 24, fontWeight: 600 }}>{device.name}</h1></div>
            <div className="st-card-body">
              <dl className="st-detail-fields">
                <div><dt>IMEI</dt><dd>{device.imei}</dd></div>
                <div><dt>Speed</dt><dd>{speed != null ? `${Math.round(Number(speed))} km/h` : "—"}</dd></div>
                <div><dt>Ignition</dt><dd>{telem ? (telem.ignition ? "On" : "Off") : "—"}</dd></div>
                <div><dt>Last update</dt><dd>{lastUpdate ? new Date(lastUpdate).toLocaleString() : "—"}</dd></div>
                {telem?.batteryVoltage != null && <div><dt>Battery</dt><dd>{(telem.batteryVoltage / 1000).toFixed(2)} V</dd></div>}
                {telem?.latitude != null && telem.longitude != null && <div><dt>Lat / Lng</dt><dd>{Number(telem.latitude).toFixed(4)}, {Number(telem.longitude).toFixed(4)}</dd></div>}
              </dl>
              {!telem && <p className="st-muted">No telemetry yet. Data appears once the device connects.</p>}
            </div>
          </section>
          {canManage && (
            <section className="st-card" style={{ marginTop: 16 }}>
              <div className="st-card-head"><h2>Vehicle settings</h2></div>
              <form className="st-card-body" onSubmit={save}>
                <label className="st-field">
                  <span>Name</span>
                  <input className="st-input" value={name} maxLength={120} required onChange={(e) => setName(e.target.value)} />
                </label>
                {error && <p className="st-error" role="alert">{error}</p>}
                {notice && <p role="status">{notice}</p>}
                <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginTop: 12 }}>
                  <button className="st-button st-primary" disabled={isSaving}>{isSaving ? "Saving…" : "Save changes"}</button>
                  <button type="button" className="st-button" onClick={() => { setArchiveError(""); setArchiveOpen(true); }}>Archive vehicle</button>
                </div>
              </form>
            </section>
          )}
          <ConfirmDialog
            open={archiveOpen}
            title="Archive vehicle"
            message={`Archive ${device.name}? It leaves the live fleet; recorded history is preserved.`}
            confirmLabel="Archive vehicle"
            busyLabel="Archiving…"
            busy={isArchiving}
            error={archiveError}
            onConfirm={() => void archive()}
            onClose={() => setArchiveOpen(false)}
          />
        </>
      ) : (
        <p className="st-muted">No vehicle found.</p>
      )}
    </div>
  );
}
