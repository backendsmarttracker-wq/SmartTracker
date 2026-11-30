"use client";

import RouteDownloads from "@/components/signature/RouteDownloads";
import dynamic from "next/dynamic";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import HistorySearch from "@/components/signature/HistorySearch";
import { traceBreak, traceGeometry } from "@/lib/gpsTrace";
import { Suspense, useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  FiChevronLeft,
  FiChevronRight,
  FiClock,
  FiMapPin,
  FiPause,
  FiPlay,
  FiRotateCcw,
  FiSkipBack,
  FiZap,
} from "react-icons/fi";

const RouteCanvas = dynamic(() => import("@/components/RouteCanvas"), {
  ssr: false,
});

type Point = {
  id: string;
  eventTime: string;
  latitude: number;
  longitude: number;
  speedKph?: number;
  headingDeg?: number;
  ignition?: boolean;
  voltageMv?: number;
};
type Playback = {
  deviceId: string;
  deviceName: string;
  imei: string;
  points: Point[];
  distanceM: number;
  durationSeconds: number;
  averageSpeedKph: number;
  maxSpeedKph: number;
  truncated?: boolean;
  sampled?: boolean;
  trips?: Trip[];
  movingSeconds?: number;
  idleSeconds?: number;
  stoppedSeconds?: number;
};
type Trip = {
  number: number;
  startTime: string;
  endTime: string;
  distanceM: number;
  durationSeconds: number;
  idleSeconds: number;
  maxSpeedKph: number;
  averageSpeedKph: number;
};
type Segment = {
  startIndex: number;
  endIndex: number;
  moving: boolean;
  durationSeconds: number;
  distanceM: number;
  start: Point;
  end: Point;
};

export default function HistoryPage() {
  const { account, scope } = useWorkspace();
  const identity = JSON.stringify([account.id, account.roles, account.moduleAccess, scope]);
  return <Suspense fallback={<p role="status">Loading history…</p>}><HistoryRoute identity={identity} /></Suspense>;
}
function HistoryRoute({ identity }: { identity: string }) {
  const params = useSearchParams();
  return <HistoryWorkspace key={JSON.stringify([identity, params.toString()])} initialSearch={params.toString()} />;
}
function HistoryWorkspace({ initialSearch }: { initialSearch: string }) {
  const initial = new URLSearchParams(initialSearch);
  const initialFrom = initial.get("from"), initialTo = initial.get("to");
  const validRange = !!initialFrom && !!initialTo && Number.isFinite(Date.parse(initialFrom)) && Number.isFinite(Date.parse(initialTo));
  const { scope } = useWorkspace();
  const pending = useRef<AbortController | null>(null);
  useEffect(() => () => { const request = pending.current; pending.current = null; request?.abort(); }, []);
  const [panelOpen, setPanelOpen] = useState(true);
  const [deviceId, setDeviceId] = useState(initial.get("deviceId") ?? "");
  const [period, setPeriod] = useState(validRange ? "custom" : "today");
  const [from, setFrom] = useState(() => validRange ? localInput(new Date(initialFrom!)) : startOfToday());
  const [to, setTo] = useState(() => validRange ? localInput(new Date(initialTo!)) : localInput(new Date()));
  const [stopFilter, setStopFilter] = useState(() => { const value = initial.get("movement"); return value === "drives" || value === "stops" ? value : "all"; });
  const [playback, setPlayback] = useState<Playback | null>(null);
  const [cursor, setCursor] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [speed, setSpeed] = useState(1);
  const [downloadsOpen, setDownloadsOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [queryRequested, setQueryRequested] = useState(validRange && !!initial.get("deviceId"));
  const autoplayRef = useRef(initial.get("autoplay") === "1");

  const loadPlayback = useCallback(async () => {
    if (!deviceId || !from || !to) return;
    pending.current?.abort();
    const controller = new AbortController(); pending.current = controller;
    setLoading(true);
    setPlayback(null);
    setPlaying(false);
    setError("");
    try {
      const params = new URLSearchParams({
        deviceId,
        from: new Date(from).toISOString(),
        to: new Date(to).toISOString(),
      });
      if (scope?.length === 0) throw Error("Select an account to view history.");
      scope?.forEach((id) => params.append("organisationId", id));
      const response = await fetch(`/api/playback?${params}`, {
        cache: "no-store", signal: controller.signal,
      });
      const data = await response.json().catch(() => null);
      if (!response.ok)
        throw new Error(
          data?.message || "Playback history could not be loaded.",
        );
      if (controller.signal.aborted || pending.current !== controller) return;
      setPlayback(data);
      setCursor(0);
      if (window.matchMedia("(max-width: 860px)").matches && data?.points?.length) setPanelOpen(false);
      if (autoplayRef.current && data?.points?.length) setPlaying(true);
      autoplayRef.current = false;
    } catch (cause) {
      if (controller.signal.aborted || pending.current !== controller) return;
      setPlayback(null);
      setError(
        cause instanceof Error
          ? cause.message
          : "Playback history could not be loaded.",
      );
    } finally {
      if (pending.current === controller) { pending.current = null; setLoading(false); }
    }
  }, [deviceId, from, to, scope, setLoading, setPlayback, setPlaying, setError, setCursor, setPanelOpen]);

  useEffect(() => {
    if (!queryRequested || !deviceId || !from || !to) return;
    const initial = window.setTimeout(() => { setQueryRequested(false); void loadPlayback(); }, 0);
    return () => window.clearTimeout(initial);
  }, [deviceId, from, loadPlayback, queryRequested, to]);

  useEffect(() => {
    if (!playing || !playback?.points.length) return;
    const timer = window.setTimeout(() => {
      const next = Math.min(cursor + 1, playback.points.length - 1);
      setCursor(next);
      if (next === playback.points.length - 1) setPlaying(false);
    }, Math.max(90, 700 / speed));
    return () => window.clearTimeout(timer);
  }, [playing, playback, speed, cursor]);

  const points = useMemo(() => playback?.points ?? [], [playback]);
  const geometry = useMemo(() => traceGeometry(points), [points]);
  const togglePlayback = useCallback(() => {
    if (points.length < 2) return;
    if (!playing && cursor >= points.length - 1) setCursor(0);
    setPlaying(!playing);
  }, [cursor, playing, points.length, setCursor, setPlaying]);
  useEffect(() => {
    const keyboard = (event: KeyboardEvent) => {
      if (
        event.code !== "Space" ||
        event.defaultPrevented ||
        event.repeat ||
        points.length < 2
      )
        return;
      const target = event.target as HTMLElement;
      if (
        target.isContentEditable ||
        target.closest(
          "input, textarea, select, button, a, [role=dialog], .st-ai-panel",
        )
      )
        return;
      event.preventDefault();
      togglePlayback();
    };
    window.addEventListener("keydown", keyboard);
    return () => window.removeEventListener("keydown", keyboard);
  }, [points.length, togglePlayback]);
  const path = useMemo<[number, number][]>(
    () =>
      points.map((point) => [Number(point.longitude), Number(point.latitude)]),
    [points],
  );
  const segments = useMemo(() => buildSegments(points), [points]);
  const stops = useMemo(() => segments.filter(segment => !segment.moving && segment.durationSeconds > 0), [segments]);
  const stopMarkers = useMemo(() => stops.map((segment, index) => ({
    id: `stop-${segment.startIndex}`, lat: segment.start.latitude, lng: segment.start.longitude,
    color: "#c22a31", pulsing: false, status: "stopped", kind: "stop" as const, label: `Stop ${index + 1}`,
    hoverLabel: `Stop ${index + 1} · ${formatDuration(segment.durationSeconds)}`,
    popupHtml: `<div class="tp-popup-inner"><strong>Stop ${index + 1}</strong><p>${formatSegmentTime(segment.start.eventTime)} – ${formatSegmentTime(segment.end.eventTime)}</p><p>${formatDuration(segment.durationSeconds)}</p></div>`,
  })), [stops]);
  const shownSegments =
    stopFilter === "stops"
      ? segments.filter((segment) => !segment.moving)
      : stopFilter === "drives"
        ? segments.filter((segment) => segment.moving)
        : segments;
  const current = points[cursor] ?? null;
  const transitionMs = Math.max(90, 700 / speed);
  const currentHeading =
    current?.headingDeg ??
    routeBearing(points[Math.max(0, cursor - 1)], current);
  const progress =
    points.length > 1 ? Math.round((cursor / (points.length - 1)) * 100) : 0;
  const currentDistance = geometry.cumulative[cursor] ?? 0;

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
      setFrom(localInput(start));
      setTo(localInput(end));
    }
  }

  function exportPlayback() {
    setDownloadsOpen((open) => !open);
  }

  function jumpToTrip(trip: Trip) {
    const begin = new Date(trip.startTime).getTime();
    const index = points.findIndex((point) => new Date(point.eventTime).getTime() >= begin);
    setCursor(index < 0 ? 0 : index);
    setPlaying(true);
  }

  return (
    <div className="st-history-layout">
      {!panelOpen && (
        <button
          className="st-history-reopen st-button"
          aria-label="Open history filters"
          onClick={() => setPanelOpen(true)}
        >
          <FiClock />
          <FiChevronRight />
        </button>
      )}
      <aside
        className={`st-history-panel${panelOpen ? "" : " is-collapsed"}`}
        aria-label="History"
      >
        <header className="st-map-panel-header">
          <button
            className="st-panel-collapse"
            aria-label="Collapse history filters"
            onClick={() => setPanelOpen(false)}
          >
            <FiChevronLeft />
          </button>
          <FiClock />
          <h1>History</h1>
          <Link
            className="st-icon-button"
            title="Back to live map"
            aria-label="Back to live map"
            href={
              deviceId
                ? `/app/map?vehicle=${encodeURIComponent(deviceId)}`
                : "/app/map"
            }
          >
            <FiMapPin />
          </Link>
        </header>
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
          loading={loading}
          hasResults={Boolean(points.length)}
          onSearch={() => void loadPlayback()}
          onExport={exportPlayback}
          onClear={() => {
            setPlaying(false);
            setPlayback(null);
            setCursor(0);
          }}
        />

        {downloadsOpen && deviceId && from && to && <RouteDownloads deviceId={deviceId} from={from} to={to} scope={scope} onClose={() => setDownloadsOpen(false)} />}
        {playback?.trips && playback.trips.length > 0 && (
          <section className="st-card st-card-body" aria-label="Trips" style={{ margin: "8px 12px" }}>
            <strong>{playback.trips.length} trip{playback.trips.length === 1 ? "" : "s"}</strong>
            <small className="st-muted" style={{ display: "block" }}>Moving {formatDuration(playback.movingSeconds ?? 0)} · Idle {formatDuration(playback.idleSeconds ?? 0)} · Parked {formatDuration(playback.stoppedSeconds ?? 0)}</small>
            <ol style={{ listStyle: "none", padding: 0, margin: "8px 0 0", display: "grid", gap: 6, maxHeight: 260, overflowY: "auto" }}>
              {playback.trips.map((trip) => (
                <li key={trip.number}>
                  <button type="button" className="st-button" onClick={() => jumpToTrip(trip)} style={{ width: "100%", height: "auto", padding: "6px 10px", display: "flex", justifyContent: "space-between", gap: 8, textAlign: "left" }} aria-label={`Replay trip ${trip.number}`}>
                    <span><b>Trip {trip.number}</b><small className="st-muted" style={{ display: "block" }}>{new Date(trip.startTime).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })} – {new Date(trip.endTime).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })} · {formatDuration(trip.durationSeconds)}</small></span>
                    <span style={{ textAlign: "right" }}>{formatDistance(trip.distanceM)}<small className="st-muted" style={{ display: "block" }}>max {Math.round(trip.maxSpeedKph)} km/h</small></span>
                  </button>
                </li>
              ))}
            </ol>
          </section>
        )}
        {playback?.truncated && <p className="st-error" role="status">This period has more than 200,000 positions; the replay and totals stop there. Choose a shorter period.</p>}
        {playback?.sampled && <p className="st-muted" role="status">The route is sampled for this period. Choose a shorter period to inspect individual fixes.</p>}
        {geometry.breaks.length > 0 && <p className="st-muted" role="status">{geometry.breaks.length} trail breaks: reporting gaps or suspect jumps are not connected.</p>}
        {playback && <div className="st-card st-card-body" aria-label="Distance and stops"><strong>{period === "today" ? "Today’s kilometers" : "Distance for selected period"}: {formatDistance(playback.distanceM)}</strong><p>{stops.length} stops · {formatDuration(stops.reduce((sum, stop) => sum + stop.durationSeconds, 0))} stopped</p><small>Stops are flagged in red on the map. Select a stop to jump to its recorded position.</small></div>}
        {error && (
          <div className="m-3 rounded-md border border-[color-mix(in_srgb,var(--st-red,#c22a31)_35%,transparent)] bg-[color-mix(in_srgb,var(--st-red,#c22a31)_10%,transparent)] p-3 text-xs font-semibold text-[var(--st-red,#c22a31)]">
            {error}
          </div>
        )}
        <div className="min-h-0 flex-1 overflow-y-auto">
          {playback && (
            <div className="divide-y divide-[var(--st-line)]">
              {shownSegments.map((segment, index) => (
                <button
                  key={`${segment.start.id}-${index}`}
                  type="button"
                  onClick={() => {
                    setCursor(segment.startIndex);
                    setPlaying(false);
                  }}
                  className={`w-full px-4 py-3 text-left transition hover:bg-[var(--st-soft)] ${cursor >= segment.startIndex && cursor <= segment.endIndex ? "bg-[var(--st-blue-soft)] shadow-sm" : ""}`}
                >
                  <div className="grid grid-cols-[1fr_auto_auto] items-center gap-3">
                    <span className="text-xs font-extrabold text-[var(--st-ink)]">
                      {formatSegmentTime(segment.start.eventTime)}
                    </span>
                    <span
                      className={`grid h-7 w-7 place-items-center rounded-full border-2 text-[10px] font-extrabold ${segment.moving ? "border-[var(--st-focus,#3b82f6)] text-[var(--st-blue,#1d4ed8)]" : "border-[color-mix(in_srgb,var(--st-red,#c22a31)_35%,transparent)] text-[var(--st-red,#c22a31)]"}`}
                    >
                      {segment.moving ? "V" : "P"}
                    </span>
                    <span className="min-w-[58px] text-right text-xs font-bold text-[var(--st-ink)]">
                      {formatDuration(segment.durationSeconds)}
                    </span>
                  </div>
                  <div className="mt-2 flex items-center justify-between gap-3 text-[11px]">
                    <span className="flex min-w-0 items-center gap-1.5 text-[var(--st-secondary)]">
                      <FiMapPin className="shrink-0 text-[var(--st-green,#147638)]" />
                      {formatCoordinate(segment.start)}
                    </span>
                    <span className="shrink-0 font-bold text-[var(--st-ink)]">
                      {formatDistance(segment.distanceM)}
                    </span>
                  </div>
                  <div className="mt-1 flex min-w-0 items-center gap-1.5 text-[11px] text-[var(--st-secondary)]">
                    <FiMapPin className="shrink-0 text-[var(--st-red,#c22a31)]" />
                    {formatCoordinate(segment.end)}
                  </div>
                </button>
              ))}
              {!shownSegments.length && (
                <div className="p-6 text-center text-xs text-[var(--st-muted)]">
                  No movement or stop records in this period.
                </div>
              )}
            </div>
          )}
        </div>
      </aside>

      <main className="st-history-map">
        <RouteCanvas
          path={path}
          pathBreaks={geometry.breaks}
          stopMarkers={stopMarkers}
          onStopClick={id => { if (id.startsWith("stop-")) { setCursor(Number(id.slice(5))); setPlaying(false); } }}
          cursorIndex={points.length ? cursor : null}
          cursorHeading={currentHeading}
          cursorSpeedKph={current?.speedKph}
          playbackActive={playing}
          playbackMode
          transitionMs={transitionMs}
        />
        {!loading && !points.length && (
          <div className="pointer-events-none absolute inset-0 grid place-items-center">
            <div className="rounded-md bg-[var(--st-surface)] px-5 py-4 text-center shadow-lg">
              <FiMapPin className="mx-auto text-[var(--st-red,#c22a31)]" />
              <div className="mt-2 text-sm font-bold text-[var(--st-ink)]">
                {playback ? "No positions in this period" : "Choose a vehicle and period"}
              </div>
              <div className="mt-1 text-xs text-[var(--st-muted)]">
                {playback ? "Try another date range or vehicle." : "Select Show history to draw the route."}
              </div>
            </div>
          </div>
        )}
        {!!points.length && (
          <section aria-label="Replay controls" className="st-replay-controls absolute inset-x-3 bottom-3 z-10 mx-auto max-w-[600px] overflow-hidden rounded-md border border-[var(--st-border)] bg-[var(--st-surface)] shadow-[0_20px_55px_rgba(15,23,42,0.25)] backdrop-blur-md">
            <div className="flex items-center justify-between border-b border-[var(--st-line)] px-3 py-1.5 text-[10px] font-bold uppercase text-[var(--st-muted)]">
              <span className="flex items-center gap-2">
                <span
                  className={`h-2 w-2 rounded-full ${playing ? "animate-pulse bg-[#22a878]" : "bg-[#94a3b8]"}`}
                />
                {playing
                  ? "Playback in motion"
                  : cursor >= points.length - 1
                    ? "Playback complete"
                    : "Playback paused"}
              </span>
              <span>{progress}% complete</span>
            </div>
            <div className="flex items-center gap-3 px-3 py-2">
              <button
                type="button"
                aria-label={playing ? "Pause playback" : "Play history"}
                onClick={togglePlayback}
                disabled={points.length < 2}
                className="st-replay-control is-primary"
              >
                {playing ? <FiPause /> : <FiPlay className="ml-1" />}
              </button>
              <button
                type="button"
                title="Restart"
                aria-label="Restart playback"
                onClick={() => {
                  setCursor(0);
                  setPlaying(false);
                }}
                className="st-replay-control"
              >
                <FiSkipBack />
              </button>
              <input
                type="range"
                min={0}
                max={Math.max(0, points.length - 1)}
                value={cursor}
                onChange={(event) => {
                  setCursor(Number(event.target.value));
                  setPlaying(false);
                }}
                className="st-replay-position h-2 min-w-0 flex-1 cursor-pointer"
                aria-label="Playback position"
              />
              <button
                type="button"
                title="Playback speed"
                aria-label="Playback speed"
                onClick={() =>
                  setSpeed((value) => (value >= 16 ? 1 : value * 2))
                }
                className="st-replay-control"
              >
                {speed}x
              </button>
              <button
                type="button"
                title="Replay"
                aria-label="Replay from start"
                disabled={points.length < 2}
                onClick={() => {
                  setCursor(0);
                  setPlaying(true);
                }}
                className="st-replay-control"
              >
                <FiRotateCcw />
              </button>
            </div>
            <div className="grid gap-2 border-t border-[var(--st-line)] px-3 py-2 md:grid-cols-[1fr_auto]">
              <div className="flex min-w-0 items-start gap-2 text-xs font-semibold text-[var(--st-ink)]">
                <FiMapPin className="mt-0.5 shrink-0 text-[var(--st-red,#c22a31)]" />
                <span>{current ? formatCoordinate(current, 6) : "--"}</span>
              </div>
              <div className="flex items-center gap-2 text-xs font-bold text-[var(--st-ink)]">
                <FiClock className="text-[var(--st-red,#c22a31)]" />
                {current ? new Date(current.eventTime).toLocaleString() : "--"}
              </div>
            </div>
            <div className="grid grid-cols-2 border-t border-[var(--st-line)] bg-[var(--st-soft)] text-xs sm:grid-cols-5">
              <Metric
                icon={<FiZap />}
                value={formatVoltage(current?.voltageMv)}
                label="Battery"
              />
              <Metric
                value={`${Math.round(current?.speedKph ?? 0)} km/h`}
                label="Speed"
              />
              <Metric value={formatElapsed(points, cursor)} label="Elapsed" />
              <Metric
                value={`${Math.round(playback?.averageSpeedKph ?? 0)} km/h`}
                label="Average"
              />
              <Metric
                value={formatDistance(currentDistance)}
                label="Distance"
              />
            </div>
          </section>
        )}
      </main>
    </div>
  );
}

function Metric({
  label,
  value,
  icon,
}: {
  label: string;
  value: React.ReactNode;
  icon?: React.ReactNode;
}) {
  return (
    <div className="min-w-0 px-2.5 py-1.5">
      <span className="text-[10px] font-medium text-[var(--st-muted)]">
        {label}
      </span>
      <strong className="mt-0.5 flex items-center gap-1 truncate text-[13px] font-semibold text-[var(--st-ink)]">
        {icon}
        {value}
      </strong>
    </div>
  );
}

function buildSegments(points: Point[]) {
  if (!points.length) return [];
  const segments: Segment[] = [];
  let start = 0;
  let moving = isMoving(points[0]);
  for (let index = 1; index <= points.length; index += 1) {
    const nextMoving =
      index < points.length ? isMoving(points[index]) : !moving;
    const gap = index < points.length && traceBreak(points[index - 1], points[index]);
    if (index < points.length && nextMoving === moving && !gap) continue;
    const end = index - 1;
    segments.push({
      startIndex: start,
      endIndex: end,
      moving,
      durationSeconds: Math.max(
        0,
        (new Date(points[end].eventTime).getTime() -
          new Date(points[start].eventTime).getTime()) /
          1000,
      ),
      distanceM: distanceAlong(points.slice(start, end + 1), end - start),
      start: points[start],
      end: points[end],
    });
    start = index;
    moving = nextMoving;
  }
  return segments;
}
function isMoving(point: Point) {
  return Number(point.speedKph ?? 0) > 3;
}
function distanceAlong(points: Point[], cursor: number) {
  let meters = 0;
  for (let index = 1; index <= Math.min(cursor, points.length - 1); index += 1)
    if(!traceBreak(points[index - 1], points[index]))meters += haversine(points[index - 1], points[index]);
  return meters;
}
function haversine(a: Point, b: Point) {
  const r = 6371000;
  const p1 = (a.latitude * Math.PI) / 180;
  const p2 = (b.latitude * Math.PI) / 180;
  const dp = ((b.latitude - a.latitude) * Math.PI) / 180;
  const dl = ((b.longitude - a.longitude) * Math.PI) / 180;
  const value =
    Math.sin(dp / 2) ** 2 + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) ** 2;
  return r * 2 * Math.atan2(Math.sqrt(value), Math.sqrt(1 - value));
}
function routeBearing(from?: Point | null, to?: Point | null) {
  if (!from || !to) return 0;
  const lat1 = (from.latitude * Math.PI) / 180;
  const lat2 = (to.latitude * Math.PI) / 180;
  const deltaLng = ((to.longitude - from.longitude) * Math.PI) / 180;
  const y = Math.sin(deltaLng) * Math.cos(lat2);
  const x =
    Math.cos(lat1) * Math.sin(lat2) -
    Math.sin(lat1) * Math.cos(lat2) * Math.cos(deltaLng);
  return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
}
function startOfToday() {
  const date = new Date();
  date.setHours(0, 0, 0, 0);
  return localInput(date);
}
function localInput(date: Date) {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
}
function formatDistance(meters?: number) {
  const value = Number(meters ?? 0) / 1000;
  return `${value.toFixed(value >= 10 ? 1 : 2)} km`;
}
function formatDuration(seconds?: number) {
  const value = Math.max(0, Math.round(seconds ?? 0));
  const hours = Math.floor(value / 3600);
  const minutes = Math.floor((value % 3600) / 60);
  return hours ? `${hours}h ${minutes}m` : `${Math.max(1, minutes)} min`;
}
function formatSegmentTime(value: string) {
  return new Date(value).toLocaleString(undefined, {
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}
function formatCoordinate(point: Point, precision = 4) {
  return `${Number(point.latitude).toFixed(precision)}, ${Number(point.longitude).toFixed(precision)}`;
}
function formatElapsed(points: Point[], cursor: number) {
  if (!points.length) return "00:00:00";
  const seconds = Math.max(
    0,
    Math.round(
      (new Date(points[cursor]?.eventTime).getTime() -
        new Date(points[0].eventTime).getTime()) /
        1000,
    ),
  );
  return [
    Math.floor(seconds / 3600),
    Math.floor((seconds % 3600) / 60),
    seconds % 60,
  ]
    .map((part) => String(part).padStart(2, "0"))
    .join(":");
}
function formatVoltage(voltageMv?: number) {
  return voltageMv ? `${(voltageMv / 1000).toFixed(1)} V` : "--";
}
