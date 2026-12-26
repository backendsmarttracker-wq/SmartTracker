"use client";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import { FiActivity, FiRefreshCw, FiSearch, FiSliders, FiWifi } from "react-icons/fi";
import { LuArrowUpDown } from "react-icons/lu";
import { csvDownload } from "@/components/signature/data";
import FleetRow, { vehiclePills } from "./FleetRow";
import { CONNECTIVITY_FILTERS, FLEET_SORTS, STATUS_FILTERS, addressKey, locationLine, shortName, statKey, timeAgo, type StatusCounts, type StatusFilterKey, type StatusMode } from "./fleetModel";
import { useVehicleAddresses, type LiveFleet } from "./useLiveFleet";

/** Narrowest card on the fleet page; wider screens fit two or three side by side. */
const CARD_WIDTH = 360;

export function StatusFilters({ counts, active, onChange, mode }: {
  counts: StatusCounts;
  active: StatusFilterKey;
  onChange: (key: StatusFilterKey) => void;
  mode: StatusMode;
}) {
  const items = mode === "motion" ? STATUS_FILTERS.filter((item) => item.key !== "all") : CONNECTIVITY_FILTERS;
  return (
    <div className="st-fleet-filters" role="group" aria-label="Filter by status">
      {items.map((item) => (
        <button
          key={item.key}
          type="button"
          aria-pressed={active === item.key}
          data-empty={counts[item.key] === 0 ? "true" : undefined}
          aria-label={`${item.label}: ${counts[item.key]}`}
          onClick={() => onChange(active === item.key ? "all" : item.key)}
          style={{ "--status-color": item.color } as React.CSSProperties}
        >
          <span><i />{item.label}</span>
          <strong>{counts[item.key].toLocaleString()}</strong>
        </button>
      ))}
    </div>
  );
}

function exportVehicles({ visibleDevices, telemetry }: LiveFleet) {
  csvDownload(
    `live-vehicles-${new Date().toISOString().slice(0, 10)}.csv`,
    ["Vehicle", "Plate", "IMEI", "Status", "Speed (km/h)", "Latitude", "Longitude", "Last received"],
    visibleDevices.map((device) => {
      const point = telemetry[device.id] ?? null;
      return [shortName(device), device.vehiclePlate ?? device.plateNumber, device.imei, statKey(point), point?.speedKph, point?.latitude, point?.longitude, point?.receivedAt ?? point?.eventTime];
    }),
  );
}

type FleetListProps = {
  fleet: LiveFleet;
  selected: string | null;
  canTrips: boolean;
  /** Cards side by side when there is room (the fleet page) instead of a single column (the map's panel). */
  grid?: boolean;
  /** Extra controls at the end of the title row. */
  controls?: ReactNode;
  onSelect: (id: string) => void;
  onShare: (id: string) => void;
  onTrips: (id: string) => void;
  onDetails: (id: string) => void;
  onVideo: (id: string) => void;
};

/** Search, status filters and the live vehicle cards. Used by the map's docked panel and by the fleet page. */
export default function FleetList({ fleet, selected, canTrips, grid = false, controls, ...actions }: FleetListProps) {
  const { visibleDevices, telemetry, fuelByVehicle, dashcamByVehicle, statusCounts, statusMode, activeStatus, fleetSort, plateCounts, pins, loading } = fleet;
  const scroller = useRef<HTMLDivElement | null>(null);
  const [lanes, setLanes] = useState(1);
  useEffect(() => {
    if (!grid || !scroller.current) return;
    const observer = new ResizeObserver(([entry]) => setLanes(Math.max(1, Math.min(4, Math.floor(entry.contentRect.width / CARD_WIDTH)))));
    observer.observe(scroller.current);
    return () => observer.disconnect();
  }, [grid]);
  // Only the cards in view (plus a small overscan) are mounted.
  // eslint-disable-next-line react-hooks/incompatible-library -- the virtualizer is read during render by design.
  const rows = useVirtualizer({
    count: visibleDevices.length,
    getScrollElement: () => scroller.current,
    estimateSize: () => 126,
    lanes,
    gap: 8,
    paddingStart: 2,
    paddingEnd: 12,
    overscan: 4,
    getItemKey: (index) => String(visibleDevices[index].id),
  });
  const items = rows.getVirtualItems().filter((item) => visibleDevices[item.index]);
  const addresses = useVehicleAddresses(items.map((item) => String(visibleDevices[item.index].id)), telemetry);
  const sortLabel = FLEET_SORTS.find((item) => item.key === fleetSort)?.label ?? "Last update";
  const connectivity = statusMode === "connectivity";
  return (
    <>
      <div className="st-live-list-head">
        <div className="st-live-list-title">
          <h2 className="st-live-list-name">
            <em>All vehicles</em> <span>{statusCounts.all}</span>
          </h2>
          <div>
            {/* One toggle: motion status or connectivity decides what the cells count and the rows say. */}
            <button
              type="button"
              className={`st-icon-button st-live-mode-toggle${connectivity ? " is-active" : ""}`}
              aria-pressed={connectivity}
              aria-label={connectivity ? "Showing connectivity. Switch to motion status" : "Showing motion status. Switch to connectivity"}
              title={connectivity ? "Connectivity: online, offline, never connected. Click for motion status" : "Motion status. Click for connectivity"}
              onClick={() => { fleet.setStatusMode(connectivity ? "motion" : "connectivity"); fleet.setActiveStatus("all"); }}
            >
              {connectivity ? <FiWifi size={16} /> : <FiActivity size={16} />}
            </button>
            <button type="button" className="st-icon-button" aria-label="Refresh vehicles" onClick={() => void fleet.reload(true)}>
              <FiRefreshCw size={16} />
            </button>
            <details className="st-live-filter st-live-sort">
              <summary className="st-icon-button" aria-label={`Sort fleet: ${sortLabel}`} title={`Sort: ${sortLabel}`} data-active={fleetSort !== "updated" || undefined}>
                <LuArrowUpDown size={16} />
              </summary>
              <div className="st-popover st-sort-menu" role="menu" aria-label="Sort fleet">
                {FLEET_SORTS.map((item) => (
                  <button
                    key={item.key}
                    type="button"
                    role="menuitemradio"
                    aria-checked={fleetSort === item.key}
                    className={fleetSort === item.key ? "is-on" : undefined}
                    onClick={(event) => { fleet.setFleetSort(item.key); event.currentTarget.closest("details")?.removeAttribute("open"); }}
                  >
                    {item.label}
                  </button>
                ))}
              </div>
            </details>
            <details className="st-live-filter">
              <summary className="st-icon-button" aria-label="Filter vehicles">
                <FiSliders size={16} />
              </summary>
              <div className="st-popover">
                <label className="st-field">
                  <span>Vehicle status</span>
                  <select className="st-input" value={activeStatus} onChange={(event) => fleet.setActiveStatus(event.target.value as StatusFilterKey)}>
                    {[...STATUS_FILTERS, ...CONNECTIVITY_FILTERS].map((item) => <option key={item.key} value={item.key}>{item.label}</option>)}
                  </select>
                </label>
                <button type="button" className="st-button st-small" onClick={() => exportVehicles(fleet)}>
                  Export visible vehicles
                </button>
              </div>
            </details>
            {controls}
          </div>
        </div>
        <label className="st-search">
          <FiSearch size={15} />
          <input
            type="search"
            enterKeyHint="search"
            value={fleet.search}
            onChange={(event) => fleet.setSearch(event.target.value)}
            aria-label="Search live fleet"
            placeholder="Search name, plate, IMEI or driver"
          />
        </label>
        <StatusFilters counts={statusCounts} active={activeStatus} onChange={fleet.setActiveStatus} mode={statusMode} />
      </div>
      <div className="st-live-rows" ref={scroller}>
        {loading ? (
          <div className="st-live-skeleton" role="status" aria-label="Loading vehicles">
            {Array.from({ length: 4 }, (_, index) => <div key={index} className="st-live-skeleton-row"><span /><span /><span /></div>)}
          </div>
        ) : !visibleDevices.length ? (
          <div className="st-empty">
            {fleet.devices.length ? "No vehicles match your filters." : "No licensed vehicles on this page."}
          </div>
        ) : (
          <div className="st-live-virtual" style={{ height: rows.getTotalSize(), position: "relative" }}>
            {items.map((item) => {
              const device = visibleDevices[item.index],
                point = telemetry[device.id] ?? null,
                key = statKey(point),
                seen = point?.receivedAt ?? point?.eventTime,
                lastKnown = key === "offline" && Boolean(seen);
              return (
                <div
                  key={device.id}
                  data-index={item.index}
                  ref={rows.measureElement}
                  style={{ position: "absolute", top: 0, left: `${(item.lane * 100) / lanes}%`, width: `${100 / lanes}%`, paddingRight: item.lane < lanes - 1 ? 8 : 0, transform: `translateY(${item.start}px)` }}
                >
                  <FleetRow
                    id={device.id}
                    name={shortName(device)}
                    status={key === "offline" ? "inactive" : key}
                    timeText={seen ? `${key === "offline" ? "Last known values," : "Last data"} ${timeAgo(seen)}` : "No data yet"}
                    location={locationLine(device, point, addresses[addressKey(point) ?? ""])}
                    lastKnown={lastKnown}
                    pills={JSON.stringify(vehiclePills(point, fuelByVehicle[device.id], dashcamByVehicle[device.id], key === "offline"))}
                    hasCamera={Boolean(dashcamByVehicle[device.id])}
                    trackerCount={device.vehiclePlate ? plateCounts.get(String(device.vehiclePlate)) ?? 1 : 1}
                    selected={selected === device.id}
                    pinned={pins.includes(String(device.id))}
                    canTrips={canTrips}
                    onTogglePin={fleet.togglePin}
                    {...actions}
                  />
                </div>
              );
            })}
          </div>
        )}
        {fleet.hasMore && !loading && (
          <div ref={fleet.setListEnd} className="st-empty" role="status" aria-live="polite">
            Loading more vehicles…
          </div>
        )}
      </div>
    </>
  );
}
