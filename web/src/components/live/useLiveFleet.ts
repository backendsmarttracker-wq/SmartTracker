"use client";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { realtimeSession, subscribeFrames } from "@/lib/realtimeTicket";
import { reverseGeocode } from "@/lib/reverseGeocode";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey } from "@/lib/scopedReadCache";
import { addressKey, compareFleet, connectivityKey, mergeTelemetry, parseStompBodies, snapshotCounts, statKey, statusMatches, telemetrySocketUrl, type DeviceRow, type FleetSnapshot, type StatusCounts, type StatusFilterKey, type StatusMode } from "./fleetModel";

export type LiveFleet = ReturnType<typeof useLiveFleet>;

/**
 * The live fleet of the accounts in scope: vehicles, their latest telemetry, fuel and camera, kept current by the
 * socket and by periodic refreshes, with the search, filter, sort and pins that decide which vehicles are listed.
 * `focusedDevice` and `requestedStatus` come from the address (?vehicle=, ?status=).
 */
export function useLiveFleet({ focusedDevice, requestedStatus }: { focusedDevice: string | null; requestedStatus: string | null }) {
  const { scope, account } = useWorkspace();
  const [allDevices, setDevices] = useState<DeviceRow[]>([]);
  const devices = useMemo(
    () => allDevices.filter((device) => scope === null || scope.includes(String(device.organisationId))),
    [allDevices, scope],
  );
  const [telemetry, setTelemetry] = useState<Record<string, DeviceRow>>({});
  const [fuelByVehicle, setFuelByVehicle] = useState<Record<string, DeviceRow>>({});
  const [dashcamByVehicle, setDashcamByVehicle] = useState<Record<string, DeviceRow>>({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [selected, setSelected] = useState<string | null>(null);
  const [activeStatus, setActiveStatus] = useState<StatusFilterKey>("all");
  const [statusMode, setStatusMode] = useState<StatusMode>("motion");
  const [fleetSort, setFleetSort] = useState("updated");
  const [pins, setPins] = useState<string[]>([]);
  const [fleetCounts, setFleetCounts] = useState<{ key: string; counts: StatusCounts } | null>(null);
  const accountId = account.id;
  useEffect(() => {
    const timer = setTimeout(() => {
      try {
        const stored = JSON.parse(localStorage.getItem(`st-map-pins:${accountId}`) ?? "[]");
        if (Array.isArray(stored)) setPins(stored.filter((id): id is string => typeof id === "string"));
      } catch { /* Browser preferences are optional. */ }
    }, 0);
    return () => clearTimeout(timer);
  }, [accountId]);
  useEffect(() => {
    const timer = setTimeout(() => {
      if (focusedDevice) setSelected(focusedDevice);
      if (requestedStatus && ["moving", "idle", "stopped", "inactive"].includes(requestedStatus))
        setActiveStatus(requestedStatus === "inactive" ? "offline" : (requestedStatus as "moving" | "idle" | "stopped"));
    }, 0);
    return () => clearTimeout(timer);
  }, [focusedDevice, requestedStatus]);
  const [vehicleSearch, setVehicleSearch] = useState("");
  const [serverSearch, setServerSearch] = useState("");
  // One continuous list: batches of 100 are appended as the user scrolls; refresh reloads every batch shown.
  const [batchState, setBatchState] = useState<{ key: string; count: number }>({ key: "", count: 1 });
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const request = useRef<AbortController | null>(null);
  const inFlight = useRef(false);
  /** The marker after the last row; the next batch loads when it scrolls into view. */
  const [listEnd, setListEnd] = useState<HTMLDivElement | null>(null);
  const scopeKey = JSON.stringify(scope);
  const fleetReadKey = scopedReadKey(account, scope, "/api/live-tracking");
  /** Set by tools that must see every vehicle, such as a nearby search. */
  const [wholeFleet, setWholeFleet] = useState(false);
  // Batches reset whenever the account scope changes; a status filter needs the whole fleet loaded.
  const batches = batchState.key === scopeKey ? batchState.count : 1;
  const loadAll = activeStatus !== "all" || wholeFleet || fleetSort !== "updated";
  useEffect(() => {
    // Load the next batch when the end of the list scrolls into view.
    if (!listEnd || !nextCursor) return;
    const observer = new IntersectionObserver((entries) => {
      if (inFlight.current || loadAll) return;
      if (entries.some((entry) => entry.isIntersecting)) setBatchState((current) => ({ key: scopeKey, count: (current.key === scopeKey ? current.count : 1) + 1 }));
    }, { rootMargin: "200px" });
    observer.observe(listEnd);
    return () => observer.disconnect();
  }, [listEnd, nextCursor, loading, scopeKey, loadAll]);
  useEffect(() => {
    const timer = setTimeout(() => { setServerSearch(vehicleSearch.trim()); setBatchState({ key: "", count: 1 }); }, 250);
    return () => clearTimeout(timer);
  }, [vehicleSearch]);

  const socketLive = useRef(false);
  const lastFullLoad = useRef(0);
  /** Vehicles on screen, read by the socket so that refreshing the list never reconnects it. */
  const liveIds = useRef<Set<string>>(new Set());
  useEffect(() => { liveIds.current = new Set(devices.map((d) => String(d.id))); }, [devices]);
  const readAgain = useRef<() => void>(() => {});
  const load = useCallback(async (showSpinner = false) => {
    lastFullLoad.current = Date.now();
    if (!showSpinner && inFlight.current) return;
    inFlight.current = true;
    request.current?.abort();
    const controller = new AbortController();request.current = controller;
    if (showSpinner && liveIds.current.size === 0) setLoading(true);
    try {
      const selectedScope = JSON.parse(scopeKey) as string[] | null;
      if (selectedScope?.length === 0) { setDevices([]); setTelemetry({}); setFuelByVehicle({}); setDashcamByVehicle({}); setNextCursor(null); return; }
      const allDevices: DeviceRow[] = [];
      let cursor: string | null = null, focused: DeviceRow | null = null;
      const snapshotKey = `st-live-fleet:${fleetReadKey}`;
      const publish = () => {
        if (focused && !allDevices.some((row) => row.id === focused!.id)) allDevices.push(focused);
        setNextCursor(cursor);
        setLoading(false);
        const list = allDevices.filter(
          (device) =>
            String(device.deviceType ?? "").toLowerCase() !== "fuel sensor",
        );
        setDevices(list);
        setSelected((prev) => {
          if (prev && list.some((d) => d.id === prev)) return prev;
          if (focusedDevice && list.some((d) => d.id === focusedDevice)) return focusedDevice;
          return null;
        });

        const liveRows = allDevices;
        const telemMap: Record<string, DeviceRow | null> = {};
        const fuelMap: Record<string, DeviceRow> = {};
        const dashcamMap: Record<string, DeviceRow> = {};
        liveRows.forEach((row) => {
          if (row.latestTelemetry)
            telemMap[String(row.id)] = row.latestTelemetry;
          if (row.latestFuel) fuelMap[String(row.id)] = row.latestFuel;
          if (row.dashcam) dashcamMap[String(row.id)] = row.dashcam;
        });
        setFuelByVehicle(fuelMap);
        setDashcamByVehicle(dashcamMap);
        setError("");
        setTelemetry((prev) => {
          const next: Record<string, DeviceRow> = {};
          Object.entries(telemMap).forEach(([deviceId, value]) => {
            const merged = mergeTelemetry(prev[deviceId], value);
            if (merged) next[deviceId] = merged;
          });
          return next;
        });
      };
      // First paint: the last fleet seen in this browser session, refreshed in place by the request below, so the
      // panel and markers never collapse to "Loading" and zero counts while the network answers.
      if (showSpinner && liveIds.current.size === 0) {
        try {
          const cached = JSON.parse(sessionStorage.getItem(snapshotKey) ?? "null") as DeviceRow[] | null;
          if (Array.isArray(cached) && cached.length) { allDevices.push(...cached); publish(); allDevices.length = 0; }
        } catch { /* The snapshot is a convenience. */ }
      }
      for (let batch = 0; batch < (loadAll ? 50 : batches); batch++) {
        const query = new URLSearchParams({ tab: "objects-page", limit: "100", search: serverSearch });
        if (cursor) query.set("after", cursor);
        if (focusedDevice) query.set("deviceId", focusedDevice);
        selectedScope?.forEach((id) => query.append("organisationId", id));
        const url = `/api/live-tracking?${query}`;
        const page = await scopedJsonRead<{ content: DeviceRow[]; focused?: DeviceRow; hasMore: boolean; nextCursor: string | null }>(url, fleetReadKey + url, controller.signal);
        if (controller.signal.aborted) return;
        (page?.content ?? []).forEach((row: DeviceRow) => { if (!allDevices.some((seen) => seen.id === row.id)) allDevices.push(row); });
        focused = focused ?? page?.focused ?? null;
        cursor = page?.hasMore ? page.nextCursor : null;
        publish();
        if (batch === 0 && !serverSearch && !focusedDevice) {
          try { sessionStorage.setItem(snapshotKey, JSON.stringify(allDevices.slice(0, 300))); } catch { /* Storage may be full or blocked. */ }
        }
        if (!cursor) break;
      }
    } catch (cause) {
      if (controller.signal.aborted) return;
      // A shared read cancelled under us (another screen cleared the cache) is not a failure: read again quietly.
      if ((cause as Error)?.name === "AbortError") { window.setTimeout(() => { if (request.current === controller) readAgain.current(); }, 1200); return; }
      setError(cause instanceof Error ? cause.message : "The live fleet could not be refreshed.");
    } finally {
      if (request.current === controller) inFlight.current = false;
      if (!controller.signal.aborted) setLoading(false);
    }
  }, [scopeKey, fleetReadKey, batches, loadAll, serverSearch, focusedDevice]);

  useEffect(() => { readAgain.current = () => void load(); }, [load]);
  useEffect(() => {
    const initial = window.setTimeout(() => { void load(true); }, 0);
    return () => { window.clearTimeout(initial); request.current?.abort(); };
  }, [load]);

  // Full refreshes back up the live stream: every 5 s while it is down, every 30 s while it is live, never while
  // the tab is hidden. (Reloading every batch every 5 s on top of the stream was the main live-map load.)
  useEffect(() => {
    const interval = setInterval(() => {
      if (document.hidden) return;
      if (socketLive.current && Date.now() - lastFullLoad.current < 30000) return;
      lastFullLoad.current = Date.now();
      void load(false);
    }, 5000);
    const onVisible = () => { if (!document.hidden && Date.now() - lastFullLoad.current > 10000) { lastFullLoad.current = Date.now(); void load(false); } };
    document.addEventListener("visibilitychange", onVisible);
    return () => { clearInterval(interval); document.removeEventListener("visibilitychange", onVisible); };
  }, [load]);

  // The socket stays open for the page's lifetime; membership is read from a ref, so refreshing the list never
  // reconnects it. Messages are applied in one state update per 250 ms instead of one render per message.
  const hasDevices = devices.length > 0;

  useEffect(() => {
    if (
      !hasDevices ||
      process.env.NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED === "false"
    )
      return;
    let closed = false;
    let reconnectId: number | null = null;
    let socket: WebSocket | null = null;
    let flushId: number | null = null;
    const pending = new Map<string, DeviceRow>();
    const flush = () => {
      flushId = null;
      if (!pending.size) return;
      const batch = new Map(pending);
      pending.clear();
      setTelemetry((prev) => {
        const next = { ...prev };
        batch.forEach((payload, deviceId) => { next[deviceId] = mergeTelemetry(prev[deviceId], payload) ?? payload; });
        return next;
      });
    };

    function connect() {
      if (closed) return;
      let stompBuffer = "";
      let subscribed = false;
      let telemetryTopics: string[] = [];
      try {
        socket = new WebSocket(telemetrySocketUrl());
      } catch {
        reconnectId = window.setTimeout(connect, 5000);
        return;
      }

      socket.onopen = async () => {
        try {
          const { ticket, topics } = await realtimeSession();
          telemetryTopics = topics.telemetry;
          if (!closed && socket?.readyState === WebSocket.OPEN)
            socket.send(`CONNECT\naccept-version:1.2\nheart-beat:0,0\nauthorization:Bearer ${ticket}\n\n\0`);
        } catch { socket?.close(); }
      };
      socket.onmessage = (event) => {
        stompBuffer += String(event.data);
        if (!subscribed && stompBuffer.includes("CONNECTED")) {
          subscribed = true;
          socketLive.current = true;
          // Root receives the fleet-wide topic; everyone else only their readable account topics.
          subscribeFrames("sub-live-telemetry", telemetryTopics).forEach((frame) => socket?.send(frame));
        }
        parseStompBodies(stompBuffer).forEach((payload) => {
          const deviceId = String(payload.deviceId ?? "");
          if (!liveIds.current.has(deviceId)) return;
          pending.set(deviceId, mergeTelemetry(pending.get(deviceId), payload) ?? payload);
        });
        if (pending.size && flushId === null) flushId = window.setTimeout(flush, 250);
        if (stompBuffer.includes("\0")) stompBuffer = "";
      };
      socket.onclose = () => {
        socketLive.current = false;
        if (!closed) reconnectId = window.setTimeout(connect, 5000);
      };
      socket.onerror = () => {
        socket?.close();
      };
    }

    connect();
    return () => {
      closed = true;
      socketLive.current = false;
      if (reconnectId !== null) window.clearTimeout(reconnectId);
      if (flushId !== null) window.clearTimeout(flushId);
      socket?.close();
    };
  }, [hasDevices]);

  const pageCounts = useMemo(() => {
    const counts: StatusCounts = {
      all: devices.length,
      moving: 0,
      idle: 0,
      stopped: 0,
      offline: 0,
      online: 0,
      disconnected: 0,
      never: 0,
    };
    devices.forEach((d) => {
      const point = telemetry[d.id] ?? null;
      counts[statKey(point)] += 1;
      counts[connectivityKey(point)] += 1;
    });
    return counts;
  }, [devices, telemetry]);
  // When the whole fleet is loaded, counts use exactly the rules that filter the rows, so a pill's number
  // always equals the rows it shows. Only while more batches remain do the server's fleet-wide totals apply.
  const fleetWide = fleetCounts?.key === scopeKey ? fleetCounts.counts : null;
  const statusCounts = nextCursor ? (fleetWide ?? pageCounts) : pageCounts;
  useEffect(() => {
    const controller = new AbortController();
    let inFlight = false;
    const loadCounts = async () => {
      if (inFlight) return;
      inFlight = true;
      try {
        const ids = JSON.parse(scopeKey) as string[] | null;
        if (ids?.length === 0) return;
        const query = new URLSearchParams();
        ids?.forEach((id) => query.append("organisationId", id));
        const response = await fetch(`/api/dashboard/snapshot?${query}`, { cache: "no-store", signal: controller.signal });
        if (!response.ok) return;
        const data = (await response.json().catch(() => null)) as { fleet?: FleetSnapshot } | null;
        const counts = data?.fleet ? snapshotCounts(data.fleet) : null;
        if (counts && !controller.signal.aborted) setFleetCounts({ key: scopeKey, counts });
      } catch {
        // Keep the page counts when the aggregate is unavailable.
      } finally {
        inFlight = false;
      }
    };
    const initial = window.setTimeout(() => { void loadCounts(); }, 0);
    const interval = window.setInterval(() => { void loadCounts(); }, 30000);
    return () => { controller.abort(); window.clearTimeout(initial); window.clearInterval(interval); };
  }, [scopeKey]);

  // While the pointer is over the list its order is frozen, so a row never moves under the cursor as live updates
  // arrive; the order catches up when the pointer leaves.
  const [frozenOrder, setFrozenOrder] = useState<Map<string, number> | null>(null);
  const visibleDevices = useMemo(() => {
    const query = vehicleSearch.trim().toLowerCase();
    return devices
      .filter((d) => {
        const telem = telemetry[d.id] ?? null;
        if (!statusMatches(telem, activeStatus)) return false;
        if (!query) return true;
        const haystack = [
          d.name,
          d.vehiclePlate,
          d.plateNumber,
          d.imei,
          d.driverName,
          d.ownerName,
          d.simNumber,
          telem?.address,
          telem?.lastAddress,
        ]
          .filter(Boolean)
          .join(" ")
          .toLowerCase();
        return haystack.includes(query);
      })
      .sort((a, b) => {
        if (frozenOrder) {
          const left = frozenOrder.get(String(a.id)) ?? Number.MAX_SAFE_INTEGER, right = frozenOrder.get(String(b.id)) ?? Number.MAX_SAFE_INTEGER;
          if (left !== right) return left - right;
        }
        return Number(pins.includes(String(b.id))) - Number(pins.includes(String(a.id))) || compareFleet(a, b, fleetSort, telemetry);
      });
  }, [activeStatus, devices, telemetry, vehicleSearch, pins, fleetSort, frozenOrder]);
  const plateCounts = useMemo(() => {
    const counts = new Map<string, number>();
    for (const row of devices) if (row.vehiclePlate) counts.set(String(row.vehiclePlate), (counts.get(String(row.vehiclePlate)) ?? 0) + 1);
    return counts;
  }, [devices]);
  const togglePin = useCallback((id: string) => {
    setPins((current) => {
      const next = current.includes(id) ? current.filter((value) => value !== id) : [...current, id];
      try { localStorage.setItem(`st-map-pins:${accountId}`, JSON.stringify(next)); } catch { /* Browser preferences are optional. */ }
      return next;
    });
  }, [accountId]);

  return {
    devices, visibleDevices, telemetry, fuelByVehicle, dashcamByVehicle, loading, error, reload: load, hasMore: Boolean(nextCursor), setListEnd,
    selected, setSelected, search: vehicleSearch, setSearch: setVehicleSearch, activeStatus, setActiveStatus, statusMode, setStatusMode,
    fleetSort, setFleetSort, statusCounts, plateCounts, pins, togglePin, setFrozenOrder, wholeFleet, setWholeFleet, scopeKey,
  };
}

/** Street addresses for the given vehicles, looked up one at a time and kept while the page is open. */
export function useVehicleAddresses(ids: (string | null)[], telemetry: Record<string, DeviceRow>) {
  const [addresses, setAddresses] = useState<Record<string, string>>({});
  const wanted = JSON.stringify([...new Set(ids.filter(Boolean))]);
  useEffect(() => {
    let cancelled = false, busy = false;
    const resolve = async () => {
      if (busy) return;
      busy = true;
      try {
        for (const id of JSON.parse(wanted) as string[]) {
          if (cancelled) break;
          const point = telemetry[id], key = addressKey(point ?? null);
          if (!key || addresses[key] || point?.address || point?.lastAddress) continue;
          const label = await reverseGeocode(point.latitude, point.longitude);
          if (!cancelled && label) setAddresses((previous) => ({ ...previous, [key]: label }));
        }
      } finally { busy = false; }
    };
    void resolve();
    const retry = window.setInterval(() => void resolve(), 16000);
    return () => { cancelled = true; window.clearInterval(retry); };
  }, [wanted, telemetry, addresses]);
  return addresses;
}
