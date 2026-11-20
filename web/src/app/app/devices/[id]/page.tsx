"use client";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import CommandsDialog from "@/components/signature/CommandsDialog";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { FiActivity, FiArrowLeft, FiBattery, FiClock, FiCpu, FiMapPin, FiPower, FiX } from "react-icons/fi";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { canManageDevices } from "@/components/signature/access";
import { clearScopedReads } from "@/lib/scopedReadCache";
import { cleanCarrier, cleanSim } from "@/lib/simText";
import styles from "./device.module.css";

type Device = {
  id: string;
  imei: string;
  name: string;
  vehiclePlate?: string | null;
  deviceType?: string | null;
  organisationName?: string | null;
  simNumber?: string | null;
  mobileCarrier?: string | null;
  status?: string | null;
  createdAt?: string;
};
type Telemetry = {
  speedKph?: number | null;
  ignition?: boolean | null;
  eventTime?: string | null;
  receivedAt?: string | null;
  voltageMv?: number | null;
  latitude?: number | null;
  longitude?: number | null;
} | null;

async function messageFrom(response: Response, fallback: string) {
  const data = (await response.json().catch(() => null)) as { message?: string } | null;
  return data?.message ?? fallback;
}

function ago(value: string | null | undefined, now: number) {
  if (!value) return "Never";
  const seconds = Math.max(0, Math.round((now - new Date(value).getTime()) / 1000));
  if (!Number.isFinite(seconds)) return "Never";
  if (seconds < 60) return "Just now";
  if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
  if (seconds < 86400) return `${Math.floor(seconds / 3600)} h ago`;
  return `${Math.floor(seconds / 86400)} days ago`;
}

export default function DeviceDetailPage() {
  const { id: rawId } = useParams<{ id: string }>();
  const id = String(rawId ?? "");
  const router = useRouter();
  const { account } = useWorkspace();
  const canManage = canManageDevices(account);
  const [device, setDevice] = useState<Device | null>(null);
  const [telem, setTelem] = useState<Telemetry>(null);
  const [telemNote, setTelemNote] = useState("");
  const [checkedAt, setCheckedAt] = useState(0);
  const [isLoading, setIsLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [name, setName] = useState("");
  const [isSaving, setIsSaving] = useState(false);
  const [archiveOpen, setArchiveOpen] = useState(false);
  const [isArchiving, setIsArchiving] = useState(false);
  const [archiveError, setArchiveError] = useState("");
  const [commandsOpen, setCommandsOpen] = useState(false);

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
      setCheckedAt(Date.now());
      const tr = await fetch(`/api/telemetry?type=latest&deviceId=${encodeURIComponent(id)}`, { cache: "no-store" }).catch(() => null);
      if (tr?.ok) {
        setTelem(await tr.json().catch(() => null));
        setTelemNote("");
      } else {
        setTelem(null);
        // Data withheld (suspended account or no active licence) is not the same as a silent device.
        setTelemNote(
          tr?.status === 403
            ? "Live data is unavailable: this vehicle's account is suspended or its licence has ended."
            : tr?.status === 404 || tr?.status === 204
              ? "No data yet. It appears once the device connects."
              : "Live data could not be loaded right now.",
        );
      }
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
      setNotice("Saved.");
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

  const seen = telem?.receivedAt ?? telem?.eventTime ?? null;
  const online = seen ? checkedAt - new Date(seen).getTime() < 15 * 60 * 1000 : false;
  const hasFix = telem?.latitude != null && telem?.longitude != null;
  const sim = cleanSim(device?.simNumber);
  const carrier = cleanCarrier(device?.mobileCarrier);

  return (
    <div className={styles.wrap}>
      <section className={styles.card} aria-labelledby="device-title">
        <header className={styles.head}>
          <Link href="/app/devices" className={styles.back} aria-label="Back to live map"><FiArrowLeft size={16} /></Link>
          <div className={styles.titles}>
            <h1 id="device-title">{device ? device.vehiclePlate || device.name : "Vehicle"}</h1>
            {device && (
              <p className={online ? styles.online : styles.offline}>
                <i />
                {telem ? (online ? "Online" : "Offline") : "No live data"} · {ago(seen, checkedAt)}
              </p>
            )}
          </div>
          <Link href="/app/devices" className={styles.close} aria-label="Close"><FiX size={18} /></Link>
        </header>

        {isLoading ? (
          <p role="status" className={styles.muted}>Loading vehicle…</p>
        ) : loadError ? (
          <div className={styles.section}>
            <p className="st-error" role="alert">{loadError}</p>
            <button type="button" className="st-button" onClick={() => void load()}>Retry</button>
          </div>
        ) : device ? (
          <>
            {telemNote && <p className={styles.note} role="status">{telemNote}</p>}
            <div className={styles.tiles}>
              <div className={styles.tile} data-hue="indigo"><FiActivity aria-hidden="true" /><span><small>Speed</small><b>{telem ? `${Math.round(Number(telem.speedKph ?? 0))} km/h` : "None"}</b></span></div>
              <div className={styles.tile} data-hue="amber"><FiPower aria-hidden="true" /><span><small>Engine</small><b>{telem?.ignition == null ? "Unknown" : telem.ignition ? "On" : "Off"}</b></span></div>
              <div className={styles.tile} data-hue="emerald"><FiBattery aria-hidden="true" /><span><small>Vehicle battery</small><b>{telem?.voltageMv ? `${(telem.voltageMv / 1000).toFixed(2)} V` : "None"}</b></span></div>
              <div className={styles.tile} data-hue="sky"><FiClock aria-hidden="true" /><span><small>Last update</small><b>{seen ? new Date(seen).toLocaleString([], { dateStyle: "medium", timeStyle: "short" }) : "Never"}</b></span></div>
            </div>
            {hasFix && (
              <div className={styles.location}>
                <FiMapPin aria-hidden="true" />
                <span>{Number(telem!.latitude).toFixed(6)}, {Number(telem!.longitude).toFixed(6)}</span>
                <Link href={`/app/devices?vehicle=${encodeURIComponent(device.id)}`}>Show on live map</Link>
              </div>
            )}
            <dl className={styles.facts}>
              <div><dt><FiCpu aria-hidden="true" />IMEI</dt><dd>{device.imei}</dd></div>
              <div><dt>Device type</dt><dd>{device.deviceType || "None"}</dd></div>
              <div><dt>SIM card</dt><dd>{sim || "None"}</dd></div>
              <div><dt>Carrier</dt><dd>{carrier || "None"}</dd></div>
              <div><dt>Account</dt><dd>{device.organisationName || "None"}</dd></div>
              <div><dt>Registered</dt><dd>{device.createdAt ? new Date(device.createdAt).toLocaleDateString() : "None"}</dd></div>
            </dl>
            {canManage && (
              <form className={styles.section} onSubmit={save}>
                <label className="st-field">
                  <span>Vehicle name</span>
                  <input className="st-input" value={name} maxLength={120} required onChange={(e) => setName(e.target.value)} />
                </label>
                {error && <p className="st-error" role="alert">{error}</p>}
                {notice && <p role="status" className={styles.saved}>{notice}</p>}
                <footer className={styles.actions}>
                  <button type="button" className="st-button" onClick={() => { setArchiveError(""); setArchiveOpen(true); }}>Archive</button>
                  <Link className="st-button" href={`/app/history?deviceId=${encodeURIComponent(device.id)}`}>History</Link>
                  <button type="button" className="st-button" onClick={() => setCommandsOpen(true)}>Commands</button>
                  <button className="st-button st-primary" disabled={isSaving}>{isSaving ? "Saving…" : "Save"}</button>
                </footer>
              </form>
            )}
            {commandsOpen && (
              <CommandsDialog
                deviceId={device.id}
                deviceName={device.vehiclePlate || device.name}
                canControlEngine={canManage}
                onClose={() => setCommandsOpen(false)}
              />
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
          <p className={styles.muted}>No vehicle found.</p>
        )}
      </section>
    </div>
  );
}
