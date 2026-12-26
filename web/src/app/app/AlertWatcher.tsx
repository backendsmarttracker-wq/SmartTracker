"use client";
import { realtimeSession, subscribeFrames } from "@/lib/realtimeTicket";

import { createElement, useCallback, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { FiBell, FiCheck, FiMapPin, FiSettings, FiVolume2, FiVolumeX } from "react-icons/fi";
import { alertLabel } from "@/lib/alertLabel";
import { alertIcon } from "@/lib/alertIcon";
import { redirectIfUnauthorized } from "@/lib/clientSession";

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AlertRow = Record<string, any>;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type SettingRow = Record<string, any>;

/**
 * Alert type → notification-preference key. Keys match the server's AlertPreferenceKey; aliases cover older
 * device-reported names. Tamper alerts share the antenna/tamper preference.
 */
const TYPE_TO_SETTING: Record<string, string> = {
  IGNITION_ANOMALY: "ignition",
  IGNITION_ON: "ignition",
  IGNITION_OFF: "ignition",
  VIBRATION_SHOCK: "vibrationShock",
  SHOCK: "vibrationShock",
  SOS: "sos",
  PANIC: "sos",
  DOOR_OPEN: "doorIntrusion",
  INTRUSION: "doorIntrusion",
  CRASH: "crash",
  COLLISION: "crash",
  IMPACT: "crash",
  LOW_EXTERNAL_BATTERY: "vehicleBatteryLimit",
  VEHICLE_BATTERY_LIMIT: "vehicleBatteryLimit",
  DEVICE_BATTERY_LIMIT: "vehicleBatteryLimit",
  LOW_INTERNAL_BATTERY: "deviceLowBattery",
  LOW_BATTERY: "deviceLowBattery",
  DEVICE_LOW_BATTERY: "deviceLowBattery",
  GPS_SIGNAL_LOSS: "gpsSignalLoss",
  LOW_GPS_SIGNAL: "gpsSignalLoss",
  GPS_JAMMING: "gpsSignalLoss",
  DEVICE_OFFLINE: "gpsSignalLoss",
  ANTENNA_CUT: "antennaTamper",
  DEVICE_TAMPER: "antennaTamper",
  TAMPER: "antennaTamper",
  POWER_CUT: "powerCut",
  POWER_RESTORED: "powerCut",
  EXTERNAL_POWER_DISCONNECTED: "powerCut",
  GEOFENCE_ENTER: "geofence",
  GEOFENCE_EXIT: "geofence",
  POI_ENTER: "geofence",
  POI_EXIT: "geofence",
  UNEXPECTED_MOVEMENT: "unexpectedMovement",
  TOWING: "unexpectedMovement",
  OVERSPEED: "overspeed",
  LOW_FUEL: "fuelTheft",
  FUEL_DRAINAGE: "fuelTheft",
  FUEL_THEFT: "fuelTheft",
  SERVICE_DUE: "serviceDue",
  TEMPERATURE_ALERT: "temperature",
  WEIGHT_LOAD_CHANGE: "weightLoad",
  HARSH_ACCEL: "acceleration",
  SUDDEN_ACCELERATION: "acceleration",
  HARSH_BRAKE: "braking",
  SUDDEN_BRAKING: "braking",
  HARSH_CORNERING: "cornering",
  SHARP_TURN: "cornering",
  IDLE_EXCEEDED: "idling",
  VEHICLE_IDLING: "idling",
};

function AlertTypeIcon({ type }: { type: unknown }) {
  return createElement(alertIcon(type), { "aria-hidden": true });
}

function alertId(alert: AlertRow) {
  return String(
    alert.id ??
      `${alert.alertType ?? alert.type}-${alert.alertTime ?? alert.receivedAt ?? ""}`,
  );
}

function alertSettingKey(alert: AlertRow) {
  if (String(alert.alertType ?? alert.type ?? "").toUpperCase().startsWith("VIDEO_") || alert.alertType === "DASHCAM_ALERT") return "dashcam";
  return (
    TYPE_TO_SETTING[
      String(alert.alertType ?? alert.type ?? "")
        .trim()
        .toUpperCase()
    ] ?? ""
  );
}

function shouldNotify(alert: AlertRow, settings: Map<string, SettingRow>) {
  const key = alertSettingKey(alert);
  const setting = key ? settings.get(key) : null;
  if (!setting) return true;
  if (setting.webNotifications === false && setting.sound !== true)
    return false;
  const vehicleIds = Array.isArray(setting.vehicleIds)
    ? setting.vehicleIds.map(String)
    : [];
  return (
    vehicleIds.length === 0 || vehicleIds.includes(String(alert.deviceId ?? ""))
  );
}

export const ALERT_SOUNDS = [
  { id: "default", label: "Default" },
  { id: "siren", label: "Siren" },
  { id: "ring", label: "Ring" },
  { id: "warn", label: "Warn" },
  { id: "chime", label: "Chime" },
  { id: "silent", label: "Mute" },
] as const;
const SOUND_KEY = "st_alert_sound";
function soundPreference(): string {
  try { return localStorage.getItem(SOUND_KEY) || "default"; } catch { return "default"; }
}

/** Short synthesised tones (no audio files): one per preference. */
function playAlertSound(preference = soundPreference()) {
  if (preference === "silent") return;
  const AudioContextClass =
    window.AudioContext ||
    (window as typeof window & { webkitAudioContext?: typeof AudioContext })
      .webkitAudioContext;
  if (!AudioContextClass) return;
  const ctx = new AudioContextClass();
  const tone = (frequency: number, start: number, length: number, type: OscillatorType = "sine", volume = 0.18) => {
    const oscillator = ctx.createOscillator();
    const gain = ctx.createGain();
    oscillator.type = type;
    oscillator.frequency.setValueAtTime(frequency, ctx.currentTime + start);
    gain.gain.setValueAtTime(0.0001, ctx.currentTime + start);
    gain.gain.exponentialRampToValueAtTime(volume, ctx.currentTime + start + 0.02);
    gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + start + length);
    oscillator.connect(gain);
    gain.connect(ctx.destination);
    oscillator.start(ctx.currentTime + start);
    oscillator.stop(ctx.currentTime + start + length + 0.02);
  };
  if (preference === "siren") { [0, 0.3, 0.6].forEach((t, i) => tone(i % 2 ? 620 : 960, t, 0.28, "sawtooth", 0.12)); }
  else if (preference === "ring") { [0, 0.12, 0.55, 0.67].forEach((t) => tone(1180, t, 0.1, "square", 0.08)); }
  else if (preference === "warn") { tone(440, 0, 0.22, "triangle"); tone(440, 0.3, 0.22, "triangle"); }
  else if (preference === "chime") { tone(784, 0, 0.25); tone(1047, 0.18, 0.4); }
  else { tone(880, 0, 0.12); tone(660, 0.12, 0.22); }
  window.setTimeout(() => void ctx.close().catch(() => undefined), 1500);
}

const ALERTS_CHANGED = "st:alerts-changed";
/** Tells every notification bell (this tab and other tabs) that alerts were acknowledged. */
export function announceAlertsChanged() {
  window.dispatchEvent(new Event(ALERTS_CHANGED));
  try { localStorage.setItem(ALERTS_CHANGED, String(Date.now())); } catch { /* same-tab event still fires */ }
}

function alertSocketUrl() {
  const apiBase = process.env.NEXT_PUBLIC_API_BASE_URL;
  const wsBase = apiBase
    ? apiBase.replace(/^http/, "ws")
    : `${window.location.protocol === "https:" ? "wss" : "ws"}://${window.location.host}`;
  return `${wsBase}/ws/websocket`;
}

function parseStompMessages(frame: string) {
  return frame
    .split("\0")
    .map((part) => part.trim())
    .filter((part) => part.startsWith("MESSAGE"))
    .map((part) => {
      const bodyStart = part.indexOf("\n\n");
      if (bodyStart < 0) return null;
      try {
        return JSON.parse(part.slice(bodyStart + 2)) as AlertRow;
      } catch {
        return null;
      }
    })
    .filter((alert): alert is AlertRow => Boolean(alert));
}

export default function AlertWatcher({
  tracking = false,
  onUnread,
}: {
  tracking?: boolean;
  onUnread?: (count: number) => void;
}) {
  const [alerts, setAlerts] = useState<AlertRow[]>([]);
  const [unread, setUnread] = useState(0);
  useEffect(() => { onUnread?.(unread); }, [onUnread, unread]);
  const [sound, setSound] = useState("default");
  const [soundMenu, setSoundMenu] = useState(false);
  const [busy, setBusy] = useState(false);
  const loadAlertsRef = useRef<() => Promise<void>>(async () => undefined);
  useEffect(() => { const timer = window.setTimeout(() => setSound(soundPreference()), 0); return () => window.clearTimeout(timer); }, []);
  function chooseSound(value: string) {
    setSound(value);
    try { localStorage.setItem(SOUND_KEY, value); } catch { /* per-browser preference only */ }
    if (value !== "silent") playAlertSound(value);
  }
  async function acknowledge(ids: string[]) {
    if (!ids.length) return;
    const response = await fetch("/api/alert-feed/acknowledge-bulk", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ ids, organisationId: null }) });
    if (!response.ok) throw Error("Could not mark as read.");
  }
  async function markRead(id: string) {
    setAlerts((current) => current.filter((item) => alertId(item) !== id));
    setUnread((count) => Math.max(0, count - 1));
    try { await acknowledge([id]); announceAlertsChanged(); } finally { void loadAlertsRef.current(); }
  }
  async function markAllRead() {
    if (busy) return; setBusy(true);
    // One server-side statement clears every unread alert in scope, however many there are.
    setAlerts([]); setUnread(0);
    try {
      const response = await fetch("/api/alert-feed/acknowledge-all", { method: "POST", headers: { "content-type": "application/json" }, body: "{}" });
      if (!response.ok) throw Error("Could not mark all as read.");
      announceAlertsChanged();
    } catch { /* the list reload below shows what is still unread */ }
    finally { setBusy(false); void loadAlertsRef.current(); }
  }
  const [settings, setSettings] = useState<Map<string, SettingRow>>(new Map());
  const [authenticated, setAuthenticated] = useState(true);
  const seenRef = useRef<Set<string>>(new Set());
  const settingsRef = useRef(settings);
  const videoPreferences = useRef({ notice: true, sound: false });
  const readyRef = useRef(false);
  const audioUnlockedRef = useRef(false);
  const authBlockedRef = useRef(false);
  const menuRef = useRef<HTMLDetailsElement>(null);
  useEffect(() => {
    const outside = (event: PointerEvent) => {
      if (
        menuRef.current?.open &&
        !menuRef.current.contains(event.target as Node)
      )
        menuRef.current.open = false;
    };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, []);

  useEffect(() => {
    settingsRef.current = settings;
  }, [settings]);

  useEffect(() => {
    function unlockAudio() {
      audioUnlockedRef.current = true;
      window.removeEventListener("click", unlockAudio);
      window.removeEventListener("keydown", unlockAudio);
    }
    window.addEventListener("click", unlockAudio);
    window.addEventListener("keydown", unlockAudio);
    return () => {
      window.removeEventListener("click", unlockAudio);
      window.removeEventListener("keydown", unlockAudio);
    };
  }, []);

  const notifyAlert = useCallback((alert: AlertRow) => {
    const activeSettings = settingsRef.current;
    if (!shouldNotify(alert, activeSettings)) return;

    const key = alertSettingKey(alert);
    const setting = key ? activeSettings.get(key) : null;
    const video = key === "dashcam";
    const webEnabled = setting?.webNotifications !== false && (!video || videoPreferences.current.notice);
    // Sound follows the bell's preference (on by default); only an alert type explicitly set to silent stays silent.
    const soundEnabled = setting?.sound !== false && (!video || videoPreferences.current.sound);

    if (webEnabled && "Notification" in window) {
      if (Notification.permission === "granted") {
        new Notification(`${alertLabel(alert.alertType, "Fleet alert")}${alert.vehicle ? ` · ${alert.vehicle}` : ""}`, {
          body: String(alert.message ?? "A new fleet alert was triggered."),
        });
      } else if (Notification.permission === "default") {
        void Notification.requestPermission();
      }
    }
    if (soundEnabled && audioUnlockedRef.current) playAlertSound();
  }, []);

  useEffect(() => {
    let cancelled = false;

    async function loadSettings() {
      if (authBlockedRef.current) return;
      const personal = await fetch("/api/video/hub/preferences", { cache: "no-store" }).catch(() => null);
      if (personal?.ok && !cancelled) { const data = await personal.json().catch(() => null); if (data && typeof data.notice === "boolean" && typeof data.sound === "boolean") videoPreferences.current = data; }
      const res = await fetch("/api/telemetry/alert-settings", {
        cache: "no-store",
      }).catch(() => null);
      if (res?.status === 401) {
        authBlockedRef.current = true;
        setAuthenticated(false);
        await redirectIfUnauthorized(res);
        return;
      }
      if (!res?.ok || cancelled) return;
      const data = await res.json().catch(() => []);
      const next = new Map<string, SettingRow>();
      if (Array.isArray(data)) {
        data.forEach((item) => {
          if (item?.alertKey) next.set(String(item.alertKey), item);
        });
      }
      setSettings(next);
    }

    void loadSettings();
    const id = window.setInterval(loadSettings, 60000);
    const changed = () => void loadSettings(); window.addEventListener("st:video-preferences", changed);
    return () => {
      cancelled = true;
      window.clearInterval(id); window.removeEventListener("st:video-preferences", changed);
    };
  }, []);

  useEffect(() => {
    let cancelled = false;

    async function loadAlerts() {
      if (authBlockedRef.current) return;
      const res = await fetch(
        "/api/alert-feed/page?acknowledged=false&page=0&size=20&sort=alertTime,desc",
        { cache: "no-store" },
      ).catch(() => null);
      if (res?.status === 401) {
        authBlockedRef.current = true;
        setAuthenticated(false);
        await redirectIfUnauthorized(res);
        return;
      }
      if (!res?.ok || cancelled) return;
      const data = await res.json().catch(() => []);
      const list: AlertRow[] = Array.isArray(data)
        ? data
        : (data?.content ?? []);
      setAlerts(list);
      setUnread(typeof data?.totalElements === "number" ? data.totalElements : list.length);

      const currentIds = new Set(list.map(alertId));
      if (!readyRef.current) {
        seenRef.current = currentIds;
        readyRef.current = true;
        return;
      }

      const fresh = list.filter(
        (alert) => !seenRef.current.has(alertId(alert)),
      );
      seenRef.current = currentIds;
      fresh.slice(0, 3).forEach(notifyAlert);
    }

    loadAlertsRef.current = loadAlerts;
    void loadAlerts();
    const id = window.setInterval(() => { if (!document.hidden) void loadAlerts(); }, 15000);
    // Any page that marks alerts read (Alerts page, other tabs) refreshes the bell immediately.
    const refresh = () => void loadAlerts();
    const storage = (event: StorageEvent) => { if (event.key === ALERTS_CHANGED) refresh(); };
    const visible = () => { if (!document.hidden) refresh(); };
    window.addEventListener(ALERTS_CHANGED, refresh);
    window.addEventListener("storage", storage);
    document.addEventListener("visibilitychange", visible);
    return () => {
      cancelled = true;
      window.clearInterval(id);
      window.removeEventListener(ALERTS_CHANGED, refresh);
      window.removeEventListener("storage", storage);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [notifyAlert]);

  useEffect(() => {
    if (process.env.NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED === "false") return;
    let closed = false;
    let reconnectId: number | null = null;
    let socket: WebSocket | null = null;

    function connect() {
      if (closed || authBlockedRef.current) return;
      let stompBuffer = "";
      let alertTopics: string[] = [];
      let subscribed = false;
      try {
        socket = new WebSocket(alertSocketUrl());
      } catch {
        reconnectId = window.setTimeout(connect, 5000);
        return;
      }

      socket.onopen = async () => {
        try {
          const { ticket, topics } = await realtimeSession();
          alertTopics = topics.alerts;
          if (!closed && socket?.readyState === WebSocket.OPEN)
            socket.send(`CONNECT\naccept-version:1.2\nheart-beat:0,0\nauthorization:Bearer ${ticket}\n\n\0`);
        } catch { socket?.close(); }
      };
      socket.onmessage = (event) => {
        stompBuffer += String(event.data);
        if (!subscribed && stompBuffer.includes("CONNECTED")) {
          // Only destinations the server offered: root receives the fleet-wide topic, others their own accounts.
          subscribed = true;
          subscribeFrames("sub-user-alerts", alertTopics).forEach((frame) => socket?.send(frame));
        }
        parseStompMessages(stompBuffer).forEach((alert) => {
          const id = alertId(alert);
          if (seenRef.current.has(id)) return;
          seenRef.current.add(id);
          setAlerts((current) =>
            [alert, ...current.filter((item) => alertId(item) !== id)].slice(
              0,
              200,
            ),
          );
          notifyAlert(alert);
        });
        if (stompBuffer.includes("\0")) stompBuffer = "";
      };
      socket.onclose = () => {
        if (!closed) reconnectId = window.setTimeout(connect, 5000);
      };
      socket.onerror = () => {
        socket?.close();
      };
    }

    connect();
    return () => {
      closed = true;
      if (reconnectId !== null) window.clearTimeout(reconnectId);
      socket?.close();
    };
  }, [notifyAlert]);

  const activeCount = unread;

  return (
    <details
      ref={menuRef}
      className={`st-notifications${tracking ? " is-map" : ""}`}
      onKeyDown={(event) => {
        if (event.key === "Escape") {
          event.stopPropagation();
          event.currentTarget.open = false;
          event.currentTarget.querySelector<HTMLElement>("summary")?.focus();
        }
      }}
    >
      <summary aria-label="Notifications" title="Notifications">
        <FiBell />
        {authenticated && activeCount > 0 && (
          <span className="st-notification-count">
            {activeCount > 99 ? "99+" : activeCount}
          </span>
        )}
      </summary>
      <section className="st-notification-feed" aria-label="Notifications">
        <header>
          <strong>Notifications</strong>
          <span>{activeCount ? `${activeCount.toLocaleString()} unread` : "All read"}</span>
          <div className="st-notification-tools">
            <button type="button" className="st-icon-button" aria-label="Mark all as read" title="Mark all as read" disabled={busy || !activeCount} onClick={() => void markAllRead()}><FiCheck /><FiCheck className="st-check-second" /></button>
            <button type="button" className="st-icon-button" aria-label={sound === "silent" ? "Turn alert sound on" : "Mute alert sound"} title={sound === "silent" ? "Turn alert sound on" : "Mute alert sound"} onClick={() => chooseSound(sound === "silent" ? "default" : "silent")}>{sound === "silent" ? <FiVolumeX /> : <FiVolume2 />}</button>
            <button type="button" className="st-icon-button" aria-label="Alert sound" title="Alert sound" aria-pressed={soundMenu} onClick={() => setSoundMenu((open) => !open)}><FiSettings /></button>
          </div>
        </header>
        {soundMenu && (
          <label className="st-notification-sound">
            <span>Sound for new alerts</span>
            <select className="st-input" value={sound} onChange={(event) => chooseSound(event.target.value)}>
              {ALERT_SOUNDS.map((option) => <option key={option.id} value={option.id}>{option.label}</option>)}
            </select>
          </label>
        )}
        {alerts.length ? (
          <ul className="st-notification-list">
            {alerts.slice(0, 8).map((alert) => {
              const id = alertId(alert);
              const severe = ["HIGH", "CRITICAL"].includes(String(alert.severity ?? "").toUpperCase());
              return (
                <li key={id}>
                  <i className={severe ? "is-severe" : undefined} aria-hidden="true" />
                  <div>
                    <p className="st-notification-top">
                      <strong><AlertTypeIcon type={alert.alertType} /> {alertLabel(alert.alertType, "Fleet alert")}</strong>
                      <time dateTime={String(alert.alertTime ?? "")}>{relativeTime(alert.alertTime)}</time>
                    </p>
                    <p className="st-notification-vehicle">{String(alert.vehicle ?? alert.deviceName ?? "Vehicle")}</p>
                    {alert.message && <p className="st-notification-message">{String(alert.message)}</p>}
                    {alert.deviceId && (
                      <Link className="st-notification-map" href={`/app/map?vehicle=${encodeURIComponent(String(alert.deviceId))}`} onClick={() => { if (menuRef.current) menuRef.current.open = false; }}>
                        <FiMapPin aria-hidden="true" />Show on map
                      </Link>
                    )}
                  </div>
                  <button type="button" className="st-icon-button" aria-label="Mark as read" title="Mark as read" onClick={() => void markRead(id)}><FiCheck /></button>
                </li>
              );
            })}
          </ul>
        ) : (
          <p className="st-notification-empty">No unread alerts.</p>
        )}
        <footer>
          <Link
            className="st-link"
            href="/app/alerts"
            onClick={() => {
              if (menuRef.current) menuRef.current.open = false;
            }}
          >
            View all alerts
          </Link>
        </footer>
      </section>
    </details>
  );
}

function relativeTime(value: unknown) {
  const time = new Date(String(value ?? "")).getTime();
  if (!Number.isFinite(time)) return "";
  const minutes = Math.max(0, Math.round((Date.now() - time) / 60000));
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.floor(minutes / 60);
  return hours < 24 ? `${hours} h ago` : `${Math.floor(hours / 24)} d ago`;
}
