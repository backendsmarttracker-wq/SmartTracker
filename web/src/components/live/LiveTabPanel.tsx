"use client";
import { useMemo, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { FiAlertTriangle, FiMapPin, FiNavigation, FiSearch } from "react-icons/fi";
import HistorySearch from "@/components/signature/HistorySearch";
import RouteDownloads from "@/components/signature/RouteDownloads";
import { alertLabel } from "@/lib/alertLabel";
import { compactAlertType, fieldText, formatNotificationTime, shortName, type DeviceRow } from "./fleetModel";

export type LiveTabRow = DeviceRow;

/** Body of the live-map drawer for the replay, alerts, geofence and place tabs. */
export default function LiveTabPanel({
  tab,
  rows,
  loading,
  devices,
  selectedDeviceId,
  notificationPreset = { filter: "all", revision: 0 },
}: {
  tab: string;
  rows: LiveTabRow[];
  loading: boolean;
  devices: DeviceRow[];
  selectedDeviceId?: string | null;
  notificationPreset?: { filter: string; revision: number };
}) {
  if (tab === "History") {
    return (
      <HistoryPanel devices={devices} selectedDeviceId={selectedDeviceId} />
    );
  }

  if (loading && tab !== "Notifications") {
    return (
      <div className="st-zone-list" aria-busy="true" aria-label={`Loading ${tab.toLowerCase()}`}>
        {[0, 1, 2].map((item) => <div key={item} className="st-zone-skeleton" />)}
      </div>
    );
  }

  if (tab === "Notifications") {
    return (
      <NotificationsTable
        key={notificationPreset.revision}
        rows={rows}
        devices={devices}
        initialFilter={notificationPreset.filter}
      />
    );
  }

  const isPlaces = tab === "Landmark";
  if (rows.length === 0) {
    return (
      <div className="st-zone-empty">
        <FiMapPin aria-hidden="true" />
        <strong>{isPlaces ? "No points of interest yet" : "No geofences yet"}</strong>
        <p>{isPlaces ? "Save depots, customers and fuel stations to see visits and arrivals." : "Draw zones around depots, sites or routes to get entry and exit alerts."}</p>
        <Link className="st-button st-primary st-small" href={isPlaces ? "/app/control/pois" : "/app/geofences"}>{isPlaces ? "Add a place" : "Create a geofence"}</Link>
      </div>
    );
  }

  return (
    <div className="st-zone-list">
      <p className="st-zone-count">{rows.length} {isPlaces ? (rows.length === 1 ? "place" : "places") : (rows.length === 1 ? "geofence" : "geofences")}</p>
      {rows.map((row) => {
        const shape = String(fieldText(row.geofenceType, isPlaces ? "Place" : "Zone")).toLowerCase();
        const radius = row.radiusM != null ? Number(row.radiusM) : null;
        return (
          <article key={row.id} className="st-zone-row">
            <span className="st-zone-icon" aria-hidden="true">{isPlaces ? <FiMapPin /> : <FiNavigation />}</span>
            <div>
              <strong>{fieldText(row.name, tab)}</strong>
              <small>{[shape.charAt(0).toUpperCase() + shape.slice(1), radius != null ? (radius >= 1000 ? `${(radius / 1000).toFixed(1)} km radius` : `${Math.round(radius)} m radius`) : null, row.category ? String(row.category) : null].filter(Boolean).join(" · ")}</small>
            </div>
            <span className={`st-zone-state${row.active ? " is-on" : ""}`}>{row.active ? "Active" : "Off"}</span>
          </article>
        );
      })}
      <Link className="st-zone-manage" href={isPlaces ? "/app/control/pois" : "/app/geofences"}>Manage {isPlaces ? "places" : "geofences"} ↗</Link>
    </div>
  );
}

function HistoryPanel({
  devices,
  selectedDeviceId,
}: {
  devices: DeviceRow[];
  selectedDeviceId?: string | null;
}) {
  const router = useRouter();
  const todayStart = useMemo(() => {
    const date = new Date();
    date.setHours(0, 0, 0, 0);
    return localDateTime(date);
  }, []);
  const todayEnd = useMemo(() => localDateTime(new Date()), []);
  const [selection, setSelection] = useState({ source: selectedDeviceId, id: selectedDeviceId ?? "" });
  if (selection.source !== selectedDeviceId) {
    setSelection({ source: selectedDeviceId, id: selectedDeviceId ?? "" });
  }
  const deviceId = selection.id || String(devices[0]?.id ?? "");
  const setDeviceId = (id: string) => setSelection({ source: selectedDeviceId, id });
  const [period, setPeriod] = useState("today");
  const [from, setFrom] = useState(todayStart);
  const [to, setTo] = useState(todayEnd);
  const [stopFilter, setStopFilter] = useState("all");
  const [downloadsOpen, setDownloadsOpen] = useState(false);

  function changePeriod(value: string) {
    setPeriod(value);
    const end = new Date();
    const start = new Date();
    if (value === "today") start.setHours(0, 0, 0, 0);
    if (value === "yesterday") {
      start.setDate(start.getDate() - 1);
      start.setHours(0, 0, 0, 0);
      end.setDate(end.getDate() - 1);
      end.setHours(23, 59, 59, 999);
    }
    if (value === "six-hours")
      start.setTime(end.getTime() - 6 * 60 * 60 * 1000);
    if (value === "day") start.setTime(end.getTime() - 24 * 60 * 60 * 1000);
    if (value === "week") start.setTime(end.getTime() - 7 * 24 * 60 * 60 * 1000);
    if (value !== "custom") {
      setFrom(localDateTime(start));
      setTo(localDateTime(end));
    }
  }

  // The replay player (route, numbered stops, drives and stops timeline, play / pause, seek and speed) lives on
  // History; the live map opens it for the chosen vehicle and period and starts playing.
  function playHistory() {
    if (!deviceId || !from || !to) return;
    const params = playbackParams(deviceId, from, to);
    params.set("autoplay", "1");
    if (stopFilter !== "all") params.set("movement", stopFilter);
    router.push(`/app/history?${params}`);
  }

  function exportHistory() {
    setDownloadsOpen((open) => !open);
  }

  return (
    <div className="space-y-3">
      <HistorySearch
        deviceId={deviceId}
        onDevice={setDeviceId}
        period={period}
        onPeriod={changePeriod}
        from={from}
        to={to}
        onFrom={(value) => {
          setFrom(value);
          setPeriod("custom");
        }}
        onTo={(value) => {
          setTo(value);
          setPeriod("custom");
        }}
        movement={stopFilter}
        onMovement={setStopFilter}
        loading={false}
        hasResults={Boolean(deviceId && from && to)}
        searchLabel="Play route"
        onSearch={playHistory}
        onExport={exportHistory}
      />
      {downloadsOpen && deviceId && from && to && <RouteDownloads deviceId={deviceId} from={from} to={to} onClose={() => setDownloadsOpen(false)} />}

    </div>
  );
}

function localDateTime(date: Date) {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
}

function playbackParams(deviceId: string, from: string, to: string) {
  return new URLSearchParams({
    deviceId,
    from: new Date(from).toISOString(),
    to: new Date(to).toISOString(),
  });
}

function NotificationsTable({
  rows,
  devices,
  initialFilter = "all",
}: {
  rows: LiveTabRow[];
  devices: DeviceRow[];
  initialFilter?: string;
}) {
  const [search, setSearch] = useState("");
  const [eventFilter, setEventFilter] = useState(initialFilter);

  const deviceNames = useMemo(() => {
    const names: Record<string, string> = {};
    devices.forEach((device) => {
      names[String(device.id)] = shortName(device);
    });
    return names;
  }, [devices]);

  const eventTypes = useMemo(
    () =>
      Array.from(
        new Set(
          rows.map((row) => compactAlertType(row.alertType)).filter(Boolean),
        ),
      ).sort(),
    [rows],
  );

  const filteredRows = useMemo(() => {
    const query = search.trim().toLowerCase();
    return rows.filter((row) => {
      const objectName = fieldText(
        row.deviceName,
        row.vehicleName,
        row.objectName,
        deviceNames[String(row.deviceId)],
        row.imei,
        row.deviceId,
      );
      const event = compactAlertType(row.alertType);
      const matchesEvent =
        eventFilter === "all" ||
        event === eventFilter ||
        (eventFilter === "emergency" &&
          ["sos", "panic"].includes(event.toLowerCase()));
      if (!matchesEvent) return false;
      if (!query) return true;
      return [objectName, event, row.message, row.severity]
        .filter(Boolean)
        .join(" ")
        .toLowerCase()
        .includes(query);
    });
  }, [deviceNames, eventFilter, rows, search]);

  return (
    <div className="st-live-alerts">
      <div className="st-live-alerts-filters">
        <label className="st-search">
          <FiSearch size={15} aria-hidden="true" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search vehicle or event"
            aria-label="Search alerts"
          />
        </label>
        <select
          className="st-input"
          value={eventFilter}
          onChange={(e) => setEventFilter(e.target.value)}
          aria-label="Event type"
        >
          <option value="all">All events</option>
          <option value="emergency">SOS / Panic</option>
          {eventTypes.map((event) => (
            <option key={event} value={event}>
              {alertLabel(event)}
            </option>
          ))}
        </select>
      </div>
      <p className="st-live-alerts-count">
        {filteredRows.length === rows.length ? `${rows.length} recent` : `${filteredRows.length} of ${rows.length}`}
      </p>
      {filteredRows.length === 0 ? (
        <p className="st-live-alerts-empty">No alerts match this filter.</p>
      ) : (
        <ul className="st-live-alerts-list">
          {filteredRows.map((row, index) => {
            const objectName = fieldText(
              row.deviceName,
              row.vehicleName,
              row.objectName,
              deviceNames[String(row.deviceId)],
              row.imei,
              row.deviceId,
            );
            const message = String(row.message ?? "").trim();
            return (
              <li key={row.id ?? `${row.deviceId}-${row.alertTime}-${index}`}>
                <FiAlertTriangle aria-hidden="true" />
                <span>
                  <b>{alertLabel(row.alertType)}</b>
                  <small>{objectName}{message ? ` · ${message}` : ""}</small>
                </span>
                <time dateTime={String(row.alertTime ?? row.receivedAt ?? "")}>
                  {formatNotificationTime(row.alertTime ?? row.receivedAt)}
                </time>
              </li>
            );
          })}
        </ul>
      )}
      <Link className="st-live-alerts-more" href="/app/alerts">Open all alerts ↗</Link>
    </div>
  );
}
