"use client";

import { useState, useMemo, useEffect, useCallback, useRef } from "react";
import dynamic from "next/dynamic";
import { useRouter, useSearchParams } from "next/navigation";
import {
  FiActivity, FiAlertTriangle, FiCamera, FiChevronLeft, FiChevronsLeft, FiChevronsRight, FiCopy, FiCrosshair, FiDroplet,
  FiHexagon, FiInfo, FiLayers, FiLock, FiMapPin, FiMaximize, FiPlay, FiShare2, FiUser, FiX,
} from "react-icons/fi";
import type { MarkerData } from "@/components/MapboxMap";
import FleetList, { StatusFilters } from "@/components/live/FleetList";
import LiveTabPanel, { type LiveTabRow } from "@/components/live/LiveTabPanel";
import SelectedVehicleCard from "@/components/live/SelectedVehicleCard";
import VehicleDetails from "@/components/live/VehicleDetails";
import { STATUS_COLOR, addressKey, coords, gpsTime, hoverLabel, isFixCurrent, isIgnitionOn, isMotionActive, locationLine, markerLabel, motionText, shortName, statKey, vehicleCardHtml, type DeviceRow } from "@/components/live/fleetModel";
import { useLiveFleet, useVehicleAddresses } from "@/components/live/useLiveFleet";
import { useVehicleDialogs } from "@/components/live/useVehicleDialogs";
import MapFuelPanel from "@/components/signature/MapFuelPanel";
import MapTripsPanel from "@/components/signature/MapTripsPanel";
import { MapOptions, useLiveMapTools } from "@/components/signature/LiveMapTools";
import { canReadModule } from "@/components/signature/access";
import { usePhoneLayout } from "@/components/signature/usePhoneLayout";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { traceGeometry, validTracePoint, type TracePoint } from "@/lib/gpsTrace";

const MapboxMap = dynamic(() => import("@/components/MapboxMap"), {
  ssr: false,
});

/** Panels over the map that the vehicle card must stay clear of. */
const CARD_AVOID = ["#st-vehicle-panel", ".st-map-dock", ".st-map-tools", ".st-exit-focus", ".st-live-drawer", ".st-map-options", ".st-vdetails", ".st-live-filter[open] > .st-popover"];

const MAP_STYLES = [
  {
    id: "streets",
    label: "Streets",
    style: "mapbox://styles/mapbox/streets-v12",
  },
  {
    id: "satellite",
    label: "Satellite",
    style: "mapbox://styles/mapbox/satellite-v9",
  },
  {
    id: "hybrid",
    label: "Hybrid",
    style: "mapbox://styles/mapbox/satellite-streets-v12",
  },
  { id: "dark", label: "Dark", style: "mapbox://styles/mapbox/dark-v11" },
  { id: "light", label: "Light", style: "mapbox://styles/mapbox/light-v11" },
  {
    id: "outdoors",
    label: "Outdoors",
    style: "mapbox://styles/mapbox/outdoors-v12",
  },
];

const TRAIL_MS = 30 * 60000;
/** The recorded trail extended to the vehicle's latest fix, ready to draw. */
function trailLine(recorded: TracePoint[], latest: DeviceRow | null) {
  const rows = [...recorded], at = gpsTime(latest);
  if (at != null && Date.now() - at <= TRAIL_MS) {
    const point = { latitude: Number(latest?.latitude), longitude: Number(latest?.longitude), eventTime: new Date(at).toISOString(), speedKph: Number(latest?.speedKph ?? 0) };
    if (validTracePoint(point)) rows.push(point);
  }
  const byTime = new Map(rows.map((row) => [row.eventTime, row]));
  const points = [...byTime.values()].sort((a, b) => Date.parse(a.eventTime) - Date.parse(b.eventTime)).slice(-1000);
  return { path: points.map((row) => [row.longitude, row.latitude] as [number, number]), breaks: traceGeometry(points).breaks };
}

export default function LiveMapPage() {
  const { scope, account } = useWorkspace();
  return <LiveMap key={JSON.stringify([account.id, account.roles, account.moduleAccess, scope])} />;
}

function LiveMap() {
  const { scope, account } = useWorkspace();
  const params = useSearchParams();
  const router = useRouter();
  // Phones: the map is a full page and the vehicle list has its own (/app/fleet), so the docked column is not rendered.
  const phone = usePhoneLayout();
  const fleet = useLiveFleet({ focusedDevice: params.get("vehicle"), requestedStatus: params.get("status") });
  const { devices, visibleDevices, telemetry, fuelByVehicle, dashcamByVehicle, loading, selected, setSelected, scopeKey } = fleet;
  const { dialogs, notify, openShare, openCamera, streaming, onControl } = useVehicleDialogs();
  const [hoveredVehicleId, setHoveredVehicleId] = useState<string | null>(null);
  const [detailsDeviceId, setDetailsDeviceId] = useState<string | null>(null);
  const [mapStyle, setMapStyle] = useState("hybrid");
  const [vehiclePanelOpen, setVehiclePanelOpen] = useState(true);
  const [fuelOpen, setFuelOpen] = useState(false);
  const [activePanelTab, setActivePanelTab] = useState("Objects");
  const [optionsOpen, setOptionsOpen] = useState(false);
  const optionsButton = useRef<HTMLButtonElement | null>(null);
  const closeOptions = useCallback(() => {
    setOptionsOpen(false);
    // The button is hidden while the options are open, so focus returns once it is back.
    window.setTimeout(() => optionsButton.current?.focus(), 0);
  }, []);
  const tools = useLiveMapTools({ vehicles: devices as { id: string; name?: string; vehiclePlate?: string }[], fixes: telemetry, selected, onSelect: setSelected, requestedZone: params.get("geofence"), requestedPlace: params.get("place") , panel: activePanelTab === "Geofence" ? "zones" : activePanelTab === "Landmark" ? "places" : null, openPanel: (target) => { setActivePanelTab(target === "zones" ? "Geofence" : "Landmark"); setFuelOpen(false); setOptionsOpen(false); } });
  // Without the list there is nothing to scroll, so a phone loads every batch; a nearby search needs them all anyway.
  const wholeFleet = phone || tools.nearbyActive;
  if (fleet.wholeFleet !== wholeFleet) fleet.setWholeFleet(wholeFleet);
  const drawerOpen = activePanelTab !== "Objects" || fuelOpen;
  // Drawing zones needs room, so on laptop screens the fleet column folds away while a zone panel is open; other
  // panels fold it only on small windows. It comes back when the panel closes, unless the user reopened it meanwhile.
  const foldBelow = activePanelTab === "Geofence" || activePanelTab === "Landmark" ? 1600 : 1240;
  const autoFolded = useRef(false);
  useEffect(() => {
    const timer = setTimeout(() => {
      const crowded = drawerOpen && window.innerWidth < foldBelow;
      if (crowded && vehiclePanelOpen && !autoFolded.current) { autoFolded.current = true; setVehiclePanelOpen(false); }
      else if (!drawerOpen && autoFolded.current) { autoFolded.current = false; setVehiclePanelOpen(true); }
    }, 0);
    return () => clearTimeout(timer);
  }, [drawerOpen, foldBelow, vehiclePanelOpen]);
  const tabKey = JSON.stringify([scopeKey, selected, activePanelTab]);
  const [tabResult, setTabResult] = useState<{ key: string; rows: LiveTabRow[]; loading: boolean } | null>(null);
  const hasRemoteTab = !["Objects", "History", "Trips"].includes(activePanelTab);
  const tabRows = tabResult?.key === tabKey ? tabResult.rows : [];
  const tabLoading = hasRemoteTab && (tabResult?.key !== tabKey || tabResult.loading);
  const [notificationPreset] = useState({
    filter: "all",
    revision: 0,
  });
  useEffect(() => {
    const close = (event: KeyboardEvent) => {
      if (
        event.key !== "Escape" ||
        event.defaultPrevented ||
        detailsDeviceId ||
        streaming
      )
        return;
      if (optionsOpen) {
        event.preventDefault();
        closeOptions();
      } else if (fuelOpen || activePanelTab !== "Objects") {
        event.preventDefault();
        setFuelOpen(false);
        setActivePanelTab("Objects");
      }
    };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [fuelOpen, activePanelTab, optionsOpen, closeOptions, detailsDeviceId, streaming]);

  useEffect(() => {
    if (["Objects", "History", "Trips"].includes(activePanelTab)) return;
    const controller = new AbortController();
    let inFlight = false;
    const loadTab = async () => {
      if (inFlight || controller.signal.aborted) return;
      inFlight = true;
      try {
        const scopeIds = JSON.parse(scopeKey) as string[] | null;
        if (scopeIds?.length === 0) {
          setTabResult({ key: tabKey, rows: [], loading: false });
          return;
        }
        const params = new URLSearchParams({ tab: activePanelTab.toLowerCase(), limit: "50" });
        if (selected) params.set("deviceId", selected);
        scopeIds?.forEach((id) => params.append("organisationId", id));
        const res = await fetch(`/api/live-tracking?${params}`, { cache: "no-store", signal: controller.signal });
        const data = res.ok ? await res.json() : [];
        if (!controller.signal.aborted) setTabResult({ key: tabKey, rows: Array.isArray(data) ? data : [], loading: false });
      } catch {
        if (!controller.signal.aborted) setTabResult({ key: tabKey, rows: [], loading: false });
      } finally { inFlight = false; }
    };
    const initial = window.setTimeout(() => { void loadTab(); }, 0);
    const interval = window.setInterval(() => { void loadTab(); }, 10000);
    return () => { controller.abort(); window.clearTimeout(initial); window.clearInterval(interval); };
  }, [activePanelTab, selected, scopeKey, tabKey]);

  const handleShare = (e: React.MouseEvent, d: DeviceRow) => {
    e.stopPropagation();
    openShare(d);
  };

  const copyCoordinates = (e: React.MouseEvent, telem: DeviceRow | null) => {
    e.stopPropagation();
    navigator.clipboard
      .writeText(coords(telem))
      .then(() => notify("Coordinates copied"));
  };

  const selectedDevice = selected
    ? (devices.find((d) => d.id === selected) ?? null)
    : null;
  const [trailEnabled,setTrailEnabled]=useState(true);
  const [trailResult,setTrailResult]=useState<{id:string;points:TracePoint[];error:string}|null>(null);
  useEffect(()=>{
    if(!selected||!trailEnabled||!canReadModule(account,"history"))return;
    let pending:AbortController|null=null;
    const load=async()=>{
      if(document.hidden||pending)return;
      const controller=new AbortController();pending=controller;
      const end=new Date(),start=new Date(end.getTime()-30*60000);
      const params=new URLSearchParams({deviceId:selected,from:start.toISOString(),to:end.toISOString(),limit:"1000"});scope?.forEach(id=>params.append("organisationId",id));
      try{const response=await fetch(`/api/playback?${params}`,{signal:controller.signal,cache:"no-store"});const body=await response.json();if(!response.ok)throw Error(body.message??"Live trail unavailable");if(!controller.signal.aborted)setTrailResult({id:selected,points:(body.points??[]).filter(validTracePoint),error:""});}
      catch(cause){if(!controller.signal.aborted)setTrailResult({id:selected,points:[],error:(cause as Error).message});}
      finally{if(pending===controller)pending=null;}
    };
    const initial=window.setTimeout(()=>void load(),0),timer=window.setInterval(()=>void load(),60000);
    return()=>{window.clearTimeout(initial);window.clearInterval(timer);pending?.abort();};
  },[selected,trailEnabled,account,scope]);
  const selectedTelemetry=selected?telemetry[selected]:null;
  const liveTrail=useMemo(()=>{
    if(!trailEnabled||!selected||!canReadModule(account,"history"))return {path:[] as [number,number][],breaks:[] as number[]};
    return trailLine(trailResult?.id===selected?trailResult.points:[],selectedTelemetry);
  },[trailEnabled,selected,account,trailResult,selectedTelemetry]);
  const detailsDevice = detailsDeviceId
    ? (devices.find((d) => d.id === detailsDeviceId) ?? null)
    : null;

  const addresses = useVehicleAddresses([selected, detailsDeviceId, hoveredVehicleId], telemetry);
  const focusedMarkerId =
    selected ??
    (fleet.search.trim() && visibleDevices.length === 1
      ? String(visibleDevices[0].id)
      : "");

  const markers: MarkerData[] = useMemo(
    () =>
      visibleDevices
        .filter((d) => {
          const t = telemetry[d.id];
          return t?.latitude != null && t?.longitude != null;
        })
        .map((d) => {
          const t = telemetry[d.id];
          const key = statKey(t ?? null);
          const motionActive = isMotionActive(t ?? null);
          const ignitionOn = isIgnitionOn(t ?? null);
          const address = addresses[addressKey(t ?? null) ?? ""];
          return {
            id: d.id,
            lat: t.latitude,
            lng: t.longitude,
            color: STATUS_COLOR[key],
            pulsing: motionActive,
            heading: Number(t.headingDeg ?? 35),
            ignition: ignitionOn,
            moving: motionActive,
            motionLabel: motionText(t ?? null),
            objectIcon: d.objectIcon ?? d.icon ?? d.assetIcon ?? d.vehicleType,
            label: markerLabel(d),
            status: key === "offline" ? "inactive" : key,
            hoverLabel: address ? `${hoverLabel(d)} · ${address}` : hoverLabel(d),
            stale: !isFixCurrent(t ?? null),
            fixTime: gpsTime(t ?? null) ?? undefined,
            // Built only when this vehicle's card is shown, not for every vehicle on every update.
            popupHtml: () =>
              vehicleCardHtml(d, t, key, locationLine(d, t ?? null, address), coords(t ?? null)),
          };
        }),
    [addresses, visibleDevices, telemetry],
  );

  // Vehicle details, the dock drawers and the map options share the right-hand side, so only one is open at a time.
  const openDetails = useCallback((id: string) => {
    setActivePanelTab("Objects");
    setFuelOpen(false);
    setOptionsOpen(false);
    setDetailsDeviceId(id);
  }, []);
  function toggleTab(tab: string) {
    setActivePanelTab(activePanelTab === tab ? "Objects" : tab);
    setFuelOpen(false);
    setOptionsOpen(false);
  }
  function toggleOptions() {
    setOptionsOpen((open) => !open);
    setActivePanelTab("Objects");
    setFuelOpen(false);
    setDetailsDeviceId(null);
  }
  // Card actions stay the same functions between renders (the cards are memoised), so they read the fleet from a ref.
  const fleetNow = useRef({ devices, cameras: dashcamByVehicle });
  useEffect(() => { fleetNow.current = { devices, cameras: dashcamByVehicle }; }, [devices, dashcamByVehicle]);
  const shareFromCard = useCallback((id: string) => {
    const device = fleetNow.current.devices.find((row) => row.id === id);
    if (device) openShare(device);
  }, [openShare]);
  const tripsFromCard = useCallback((id: string) => {
    setSelected(id);
    setActivePanelTab("Trips");
    setFuelOpen(false);
    setOptionsOpen(false);
  }, [setSelected]);
  const detailsFromCard = useCallback((id: string) => { setSelected(id); openDetails(id); }, [openDetails, setSelected]);
  const videoFromCard = useCallback((id: string) => {
    const device = fleetNow.current.devices.find((row) => row.id === id), camera = fleetNow.current.cameras[id];
    if (device && camera) openCamera(device, camera);
  }, [openCamera]);
  const canTrips = canReadModule(account, "history");
  /** Opens the replay player with today's route already playing. */
  function replayToday(id: string) {
    const start = new Date();
    start.setHours(0, 0, 0, 0);
    router.push(`/app/history?${new URLSearchParams({ deviceId: id, from: start.toISOString(), to: new Date().toISOString(), autoplay: "1" })}`);
  }

  return (
    <div className="st-live-layout">
      {dialogs}
      {fleet.error && <div className="st-map-error" role="alert">{fleet.error}<button className="st-button" onClick={() => void fleet.reload(true)}>Retry</button></div>}
      {detailsDevice && !drawerOpen && (
        <VehicleDetails
          device={detailsDevice}
          telem={telemetry[detailsDevice.id] ?? null}
          fuel={fuelByVehicle[detailsDevice.id]}
          address={locationLine(
            detailsDevice,
            telemetry[detailsDevice.id] ?? null,
            addresses[addressKey(telemetry[detailsDevice.id] ?? null) ?? ""],
          )}
          onClose={() => setDetailsDeviceId(null)}
          onControl={onControl}
        />
      )}
      <div className="st-live-canvas">
        <MapboxMap
          {...tools.mapProps}
          markers={markers}
          route={liveTrail.path}
          routeBreaks={liveTrail.breaks}
          fitRoute={false}
          flyToId={focusedMarkerId}
          focusId={selected}
          cardAvoid={CARD_AVOID}
          center={[3.3792, 6.5244]}
          zoom={12}
          viewKey={`live:${account.id}:${scopeKey}`}
          style={MAP_STYLES.find((item) => item.id === mapStyle)?.style}
          className="h-full w-full"
          onMarkerClick={setSelected}
          onMarkerHover={setHoveredVehicleId}
        />
        {tools.drawToolbar}
        {!optionsOpen && tools.activeTool(toggleOptions)}
      </div>
      {!phone && vehiclePanelOpen && (
        <aside id="st-vehicle-panel" className={`st-live-list${visibleDevices.length || loading ? "" : " is-empty"}`} aria-label="Vehicles" onPointerEnter={() => fleet.setFrozenOrder(new Map(visibleDevices.map((device, index) => [String(device.id), index])))} onPointerLeave={() => fleet.setFrozenOrder(null)}>
          <FleetList
            fleet={fleet}
            selected={selected}
            canTrips={canTrips}
            onSelect={setSelected}
            onShare={shareFromCard}
            onTrips={tripsFromCard}
            onDetails={detailsFromCard}
            onVideo={videoFromCard}
            controls={
              <button type="button" className="st-icon-button" aria-label="Hide vehicle list" title="Hide vehicle list" aria-expanded="true" aria-controls="st-vehicle-panel" onClick={() => { fleet.setFrozenOrder(null); setVehiclePanelOpen(false); }}><FiChevronsLeft size={16} /></button>
            }
          />
        </aside>
      )}
      {phone && <div className="st-map-chips"><StatusFilters counts={fleet.statusCounts} active={fleet.activeStatus} onChange={fleet.setActiveStatus} mode="motion" /></div>}
      {phone && selectedDevice && !drawerOpen && !detailsDevice && !optionsOpen && (
        <SelectedVehicleCard
          device={selectedDevice}
          telem={telemetry[selectedDevice.id] ?? null}
          fuel={fuelByVehicle[selectedDevice.id]}
          camera={dashcamByVehicle[selectedDevice.id]}
          address={locationLine(selectedDevice, telemetry[selectedDevice.id] ?? null, addresses[addressKey(telemetry[selectedDevice.id] ?? null) ?? ""])}
          canTrips={canTrips}
          onClose={() => setSelected(null)}
          onDetails={() => openDetails(selectedDevice.id)}
          onReplay={() => replayToday(selectedDevice.id)}
          onTrips={() => toggleTab("Trips")}
          onFuel={() => { setFuelOpen(true); setActivePanelTab("Objects"); }}
          onVideo={() => videoFromCard(selectedDevice.id)}
          onShare={() => openShare(selectedDevice)}
        />
      )}
      {!phone && !vehiclePanelOpen && <button
        className="st-live-reopen"
        aria-label="Show vehicle list"
        title="Show vehicle list"
        aria-expanded="false"
        aria-controls="st-vehicle-panel"
        onClick={() => setVehiclePanelOpen(open => !open)}
      >
        <FiChevronsRight />
      </button>}
      <div className="st-map-tools">
        {selectedDevice && (
          <div className="st-map-tool-group is-vehicle">
            <button
              aria-label="Share selected vehicle"
              title="Share selected vehicle"
              onClick={(event) => handleShare(event, selectedDevice)}
            >
              <FiShare2 />
            </button>
            <button
              aria-label="Driver details"
              title="Driver details"
              onClick={() => openDetails(selectedDevice.id)}
            >
              <FiUser />
            </button>
            <button
              aria-label="Copy vehicle coordinates"
              title="Copy vehicle coordinates"
              onClick={(event) =>
                copyCoordinates(event, telemetry[selectedDevice.id] ?? null)
              }
            >
              <FiCopy />
            </button>
          </div>
        )}
        <div className="st-map-tool-group">
          <button
            aria-label="Recenter map"
            title="Recentre map"
            onClick={() => window.dispatchEvent(new CustomEvent("st-map:fit"))}
          >
            <FiCrosshair />
          </button>
          <button
            aria-label="Full screen map"
            title="Full screen"
            onClick={() => {
              const node = document.querySelector(".st-live-layout");
              if (document.fullscreenElement) void document.exitFullscreen();
              else if (node)
                void node
                  .requestFullscreen()
                  .catch(() => notify("Full screen is not available."));
            }}
          >
            <FiMaximize />
          </button>
        </div>
        <button ref={optionsButton} type="button" className="st-map-more" aria-expanded={optionsOpen} aria-controls="st-map-options" aria-label="More options" title="Map style, layers and drawing" onClick={toggleOptions}>
          {phone ? <FiLayers aria-hidden="true" /> : <FiChevronLeft aria-hidden="true" />}
          <span>More options</span>
        </button>
      </div>
      {optionsOpen && (
        <MapOptions
          mapStyles={MAP_STYLES}
          active={mapStyle}
          onStyle={setMapStyle}
          onClose={closeOptions}
          trail={{
            on: trailEnabled && canTrips,
            disabled: !canTrips,
            onChange: setTrailEnabled,
            hint: !canTrips
              ? "History is not enabled for your role or account"
              : trailEnabled && selected && trailResult?.id === selected && trailResult.error
                ? trailResult.error
                : selected ? "Last 30 minutes of recorded GPS fixes" : "Last 30 minutes of the selected vehicle",
          }}
        >
          {tools.options}
        </MapOptions>
      )}
      {selectedDevice && (
        <button
          className="st-exit-focus"
          onClick={() => {
            setSelected(null);
            setFuelOpen(false);
            setActivePanelTab("Objects");
          }}
        >
          <FiX size={14} />
          Exit focus
        </button>
      )}
      <nav className="st-map-dock" aria-label="Map tools">
        <button disabled={!canTrips} title={!canTrips ? "History is not enabled for your role or account" : "Recorded trips"} onClick={() => toggleTab("Trips")} aria-pressed={activePanelTab === "Trips"}><FiActivity /><span>Trips</span></button>
        <button
          onClick={() => toggleTab("Geofence")}
          aria-pressed={activePanelTab === "Geofence"}
        >
          <FiHexagon />
          <span>Geofences</span>
        </button>
        <button
          onClick={() => toggleTab("Landmark")}
          aria-pressed={activePanelTab === "Landmark"}
        >
          <FiMapPin />
          <span>POIs</span>
        </button>
        <button
          onClick={() => toggleTab("Notifications")}
          aria-pressed={activePanelTab === "Notifications"}
        >
          <FiAlertTriangle />
          <span>Alerts</span>
        </button>
        <hr />
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Vehicle details"}
          onClick={() =>
            selectedDevice && openDetails(selectedDevice.id)
          }
        >
          <FiInfo />
          <span>Details</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={
            !selectedDevice ? "Select a vehicle first" : "History and replay"
          }
          onClick={() => toggleTab("History")}
          aria-pressed={activePanelTab === "History"}
        >
          <FiPlay />
          <span>Replay</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Remote control"}
          onClick={() =>
            selectedDevice && openDetails(selectedDevice.id)
          }
        >
          <FiLock />
          <span>Control</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Fuel history"}
          onClick={() => {
            setFuelOpen((value) => !value);
            setActivePanelTab("Objects");
            setOptionsOpen(false);
          }}
          aria-pressed={fuelOpen}
        >
          <FiDroplet />
          <span>Fuel</span>
        </button>
        <button
          disabled={!selectedDevice || !dashcamByVehicle[selectedDevice.id]}
          title={
            !selectedDevice
              ? "Select a vehicle first"
              : !dashcamByVehicle[selectedDevice.id]
                ? "No camera assigned"
                : "Live video"
          }
          onClick={() => {
            const camera =
              selectedDevice && dashcamByVehicle[selectedDevice.id];
            if (selectedDevice && camera) openCamera(selectedDevice, camera);
          }}
        >
          <FiCamera />
          <span>Video</span>
        </button>
      </nav>
      {(activePanelTab !== "Objects" || fuelOpen) && !tools.hideZonePanel && (
        <aside
          className="st-live-drawer"
          aria-label={
            fuelOpen
              ? "Fuel"
              : activePanelTab === "History"
                ? "History and replay"
                : activePanelTab
          }
        >
          <header className="st-drawer-head">
            <span className="st-drawer-icon" aria-hidden="true">
              {fuelOpen ? <FiDroplet /> : activePanelTab === "Geofence" ? <FiHexagon /> : activePanelTab === "Landmark" ? <FiMapPin /> : activePanelTab === "Trips" ? <FiActivity /> : activePanelTab === "History" ? <FiPlay /> : <FiAlertTriangle />}
            </span>
            <span className="st-drawer-titles">
              <strong>
                {fuelOpen
                  ? "Fuel"
                  : activePanelTab === "History"
                    ? "History & replay"
                    : activePanelTab === "Geofence"
                      ? "Geofences"
                      : activePanelTab === "Landmark"
                        ? "Points of interest"
                        : activePanelTab === "Trips" ? "Trips" : "Alerts"}
              </strong>
              <small>{fuelOpen && selectedDevice ? shortName(selectedDevice) : activePanelTab === "Geofence" || activePanelTab === "Landmark" ? "Saved for your accounts" : selectedDevice ? shortName(selectedDevice) : "Whole fleet"}</small>
            </span>
            <button
              className="st-icon-button"
              aria-label="Close map drawer"
              onClick={() => {
                setActivePanelTab("Objects");
                setFuelOpen(false);
              }}
            >
              <FiX />
            </button>
          </header>
          <div className="st-live-drawer-body">
            {activePanelTab === "Trips" ? <MapTripsPanel key={selected ?? "fleet"} devices={devices.map((device) => ({ id: String(device.id), vehiclePlate: device.vehiclePlate, name: device.name }))} selectedId={selected} /> : fuelOpen && selectedDevice ? (
              <MapFuelPanel
                key={selectedDevice.id}
                deviceId={selectedDevice.id}
                latest={fuelByVehicle[selectedDevice.id] ?? null}
              />
            ) : activePanelTab === "Geofence" || activePanelTab === "Landmark" ? (
              tools.zonePanel(activePanelTab === "Geofence" ? "zones" : "places")
            ) : (
              <LiveTabPanel
                tab={activePanelTab}
                rows={tabRows}
                loading={tabLoading}
                devices={devices}
                selectedDeviceId={selected}
                notificationPreset={notificationPreset}
              />
            )}
          </div>
        </aside>
      )}
    </div>
  );
}
