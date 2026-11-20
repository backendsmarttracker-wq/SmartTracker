"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  FiAlertTriangle,
  FiBattery,
  FiDroplet,
  FiThermometer,
  FiWifi,
} from "react-icons/fi";
import PageHeader from "@/components/signature/PageHeader";
import { pageById } from "@/components/signature/navigation";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import type { Accent } from "@/components/signature/accent";


type FuelSensor = {
  id: string;
  organisationId?: string | null;
  imei: string;
  name: string;
  deviceType: string;
  vehiclePlate?: string | null;
  status: string;
  bleMacAddress?: string | null;
  gatewayDeviceName?: string | null;
  fuelMeasurementRange?: number | null;
  tankCapacityLiters?: number | null;
  sensorBatteryLowMv?: number | null;
};

type FuelReading = {
  eventTime: string;
  receivedAt: string;
  fuelLevelPct?: number | null;
  fuelLiters?: number | null;
  temperatureC?: number | null;
  rawLevel?: number | null;
  sensorBatteryMv?: number | null;
  sensorMac?: string | null;
};

type SensorRow = FuelSensor & { reading?: FuelReading | null; readingState?: string };

export default function FuelMonitoringPage() {
  const { account, scope } = useWorkspace();
  return <FuelMonitoringWorkspace key={JSON.stringify([account.id, account.roles, account.moduleAccess, scope])} />;
}
function FuelMonitoringWorkspace() {
  const [allRows, setRows] = useState<SensorRow[]>([]);
  const [page, setPage] = useState(0), [search, setSearch] = useState(""), [total, setTotal] = useState(0);
  const { scope } = useWorkspace();
  const rows = useMemo(
    () =>
      allRows.filter(
        (row) => scope === null || scope.includes(String(row.organisationId)),
      ),
    [allRows, scope],
  );
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [historyResult, setHistoryResult] = useState<{ id: string; rows: FuelReading[] } | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState("");
  const request = useRef<AbortController | null>(null);

  const loadSensors = useCallback(async (silent = false) => {
    if (request.current) return;
    const controller = new AbortController(); request.current = controller;
    if (silent) setRefreshing(true); else setLoading(true);
    setError("");
    try {
      const params = new URLSearchParams({ page: String(page), size: "25", search });
      scope?.forEach((id) => params.append("organisationId", id));
      if (scope?.length === 0) { setRows([]); setTotal(0); return; }
      const response = await fetch(`/api/fuel/sensors?${params}`, { cache: "no-store", signal: controller.signal });
      const data = await response.json();
      if (!response.ok) throw Error(data?.message ?? "Fuel sensors could not be loaded.");
      if (controller.signal.aborted) return;
      const readings: SensorRow[] = data.content.map((row: { sensor: FuelSensor; reading: FuelReading | null; readingState: string }) => ({ ...row.sensor, reading: row.reading, readingState: row.readingState }));
      setTotal(Number(data.totalElements));
      setRows(readings);
      setSelectedId((current) => current && readings.some((row) => row.id === current) ? current : readings[0]?.id ?? null);
    } catch (cause) {
      if (!controller.signal.aborted) { setRows([]); setError(cause instanceof Error ? cause.message : "Fuel sensors could not be loaded."); controller.abort(); }
    } finally {
      if (request.current === controller) { request.current = null; setLoading(false); setRefreshing(false); }
    }
  }, [scope, page, search]);

  useEffect(() => {
    const initial = window.setTimeout(() => void loadSensors(), search ? 250 : 0);
    const timer = window.setInterval(() => { if (!document.hidden) void loadSensors(true); }, 15_000);
    return () => { window.clearTimeout(initial); window.clearInterval(timer); const pending = request.current; request.current = null; pending?.abort(); };
  }, [loadSensors, search]);

  const selected = rows.find((row) => row.id === selectedId) ?? rows[0] ?? null;
  const activeId = selected?.id;
  const history = historyResult?.id === activeId ? historyResult?.rows ?? [] : [];

  useEffect(() => {
    if (!activeId) return;
    const to = new Date();
    const from = new Date(to.getTime() - 24 * 60 * 60 * 1000);
    const controller = new AbortController();
    void fetch(
      `/api/telemetry?type=fuel-history&deviceId=${activeId}&from=${from.toISOString()}&to=${to.toISOString()}&limit=24`,
      { cache: "no-store", signal: controller.signal },
    )
      .then((response) => (response.ok ? response.json() : []))
      .then((value) => { if (!controller.signal.aborted) setHistoryResult({ id: activeId, rows: Array.isArray(value) ? value : [] }); })
      .catch(() => { if (!controller.signal.aborted) setHistoryResult({ id: activeId, rows: [] }); });
    return () => controller.abort();
  }, [activeId, selected?.reading?.receivedAt]);

  const summary = useMemo(
    () => ({
      total: rows.length,
      reporting: rows.filter((row) => isFresh(row.reading?.receivedAt)).length,
      lowFuel: rows.filter(
        (row) =>
          row.reading?.fuelLevelPct != null && row.reading.fuelLevelPct < 15,
      ).length,
      lowBattery: rows.filter(
        (row) =>
          row.reading?.sensorBatteryMv != null &&
          row.reading.sensorBatteryMv <= (row.sensorBatteryLowMv ?? 3200),
      ).length,
    }),
    [rows],
  );

  return (
    <main className="min-h-full">
      <div className="mx-auto max-w-[1500px] space-y-4">
        <PageHeader
          page={pageById("fuel-overview")!}
          onRefresh={() => {
            if (!refreshing) void loadSensors(true);
          }}
        />

        {error && <p role="alert" className="st-error">{error} Use Refresh to retry.</p>}

        <section className="grid grid-cols-2 border border-[var(--st-line)] bg-[var(--st-surface)] md:grid-cols-4">
          <Metric
            icon={FiDroplet}
            label="Fuel sensors"
            value={loading ? "…" : error ? "—" : total}
            accent="teal"
          />
          <Metric
            icon={FiWifi}
            label="Reporting now"
            value={loading ? "…" : error ? "—" : summary.reporting}
            accent="green"
          />
          <Metric
            icon={FiAlertTriangle}
            label="Low fuel"
            value={loading ? "…" : error ? "—" : summary.lowFuel}
            accent="amber"
          />
          <Metric
            icon={FiBattery}
            label="Low battery"
            value={loading ? "…" : error ? "—" : summary.lowBattery}
            accent="red"
          />
        </section>

        <div className="st-table-tools"><label className="st-search"><input aria-label="Search fuel sensors" placeholder="Search sensors or IMEI" maxLength={200} value={search} onChange={(event) => { setSearch(event.target.value); setPage(0); }} /></label><span className="st-muted">Health counts use available readings on this page.</span></div>
        <section className="grid min-h-[520px] border border-[var(--st-line)] bg-[var(--st-surface)] lg:grid-cols-[minmax(0,1fr)_360px]">
          <div className="overflow-x-auto border-b border-[var(--st-line)] lg:border-b-0 lg:border-r">
            <div className="border-b border-[var(--st-line)] px-4 py-3 text-xs font-extrabold text-[var(--st-ink)]">
              Connected sensors
            </div>
            {loading ? (
              <div className="p-8 text-center text-sm text-[var(--st-muted)]">
                Loading sensors...
              </div>
            ) : rows.length === 0 ? (
              <EmptyState />
            ) : (
              <table className="st-table min-w-[760px]">
                <thead className="bg-[var(--st-soft)] text-[12.5px] uppercase text-[var(--st-secondary)]">
                  <tr>
                    <th className="px-4 py-3">Sensor / vehicle</th>
                    <th className="px-4 py-3">Level</th>
                    <th className="px-4 py-3">Litres</th>
                    <th className="px-4 py-3">Temperature</th>
                    <th className="px-4 py-3">Battery</th>
                    <th className="px-4 py-3">Last report</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.map((row) => (
                    <tr
                      key={row.id}
                      onClick={() => setSelectedId(row.id)}
                      className={`cursor-pointer border-t border-[var(--st-line)] transition-colors ${selectedId === row.id ? "bg-[var(--st-blue-soft)]" : "hover:bg-[var(--st-soft)]"}`}
                    >
                      <td className="px-4 py-3">
                        <div className="font-bold text-[var(--st-ink)]">
                          {row.name}
                        </div>
                        <div className="mt-0.5 text-[12.5px] text-[var(--st-muted)]">
                          {row.vehiclePlate || row.imei}
                        </div>
                      </td>
                      <td className="px-4 py-3">
                        {row.readingState === "Unlicensed" ? <span className="st-muted">Unlicensed</span> : <Level value={row.reading?.fuelLevelPct} />}
                      </td>
                      <td className="px-4 py-3 font-bold text-[var(--st-ink)]">
                        {number(row.reading?.fuelLiters, "L")}
                      </td>
                      <td className="px-4 py-3">
                        {number(row.reading?.temperatureC, "°C")}
                      </td>
                      <td className="px-4 py-3">
                        {row.reading?.sensorBatteryMv
                          ? `${(row.reading.sensorBatteryMv / 1000).toFixed(2)} V`
                          : "Not reported"}
                      </td>
                      <td className="px-4 py-3 text-[var(--st-muted)]">
                        {relativeTime(row.reading?.receivedAt)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>

          <aside className="p-4">
            {selected ? (
              <SensorDetails sensor={selected} history={history} />
            ) : (
              <div className="grid h-full place-items-center text-center text-xs text-[var(--st-muted)]">
                Select a fuel sensor to view its details.
              </div>
            )}
          </aside>
        </section>
        <div className="st-table-footer"><span>{loading ? "Loading…" : `Showing ${total ? page * 25 + 1 : 0}–${Math.min((page + 1) * 25, total)} of ${total} sensors`}</span><div className="st-pagination"><button type="button" className="st-button" disabled={loading || page === 0} onClick={() => setPage((current) => current - 1)}>Previous sensors</button><button type="button" className="st-button" disabled={loading || (page + 1) * 25 >= total} onClick={() => setPage((current) => current + 1)}>Next sensors</button></div></div>
      </div>
    </main>
  );
}

function Metric({
  icon: Icon,
  label,
  value,
  accent,
}: {
  icon: typeof FiDroplet;
  label: string;
  value: number | string;
  accent: Accent;
}) {
  return (
    <div data-accent={accent} className="st-accent-tile flex min-h-20 items-center gap-3 border-r border-[var(--st-line)] px-4 last:border-r-0">
      <span className="st-accent-chip h-9 w-9" aria-hidden="true">
        <Icon />
      </span>
      <div>
        <div className="text-2xl font-semibold tabular-nums text-[var(--st-ink)]">{value}</div>
        <div className="text-[12.5px] font-semibold uppercase text-[var(--st-muted)]">
          {label}
        </div>
      </div>
    </div>
  );
}

function Level({ value }: { value?: number | null }) {
  if (value == null)
    return <span className="text-[var(--st-muted)]">Not reported</span>;
  const color = value < 15 ? "#ef5268" : value < 30 ? "#e3a313" : "#22a878";
  return (
    <div className="flex items-center gap-2">
      <div className="h-1.5 w-16 overflow-hidden rounded-full bg-[var(--st-sunken)]">
        <div
          className="h-full rounded-full"
          style={{
            width: `${Math.max(0, Math.min(100, value))}%`,
            background: color,
          }}
        />
      </div>
      <strong style={{ color }}>{value.toFixed(1)}%</strong>
    </div>
  );
}

function SensorDetails({
  sensor,
  history,
}: {
  sensor: SensorRow;
  history: FuelReading[];
}) {
  const reading = sensor.reading;
  return (
    <div className="space-y-5">
      <div>
        <div className="flex items-center justify-between gap-2">
          <h2 className="font-extrabold text-[var(--st-ink)]">{sensor.name}</h2>
          <span
            className={`rounded-full px-2 py-1 text-[12.5px] font-bold uppercase ${isFresh(reading?.receivedAt) ? "bg-[var(--st-blue-soft)] text-[var(--st-green)]" : "bg-[var(--st-soft)] text-[var(--st-muted)]"}`}
          >
            {sensor.readingState ?? (!reading ? "Not reported" : isFresh(reading.receivedAt) ? "Reporting" : "Stale")}
          </span>
        </div>
        <p className="mt-1 text-[12.5px] text-[var(--st-muted)]">
          {sensor.vehiclePlate || "No vehicle label"}
        </p>
      </div>
      <div className="grid grid-cols-2 gap-px overflow-hidden border border-[var(--st-line)] bg-[var(--st-line)]">
        <Detail
          label="Fuel level"
          value={
            reading?.fuelLevelPct == null
              ? "Not reported"
              : `${reading.fuelLevelPct.toFixed(1)}%`
          }
        />
        <Detail
          label="Current volume"
          value={number(reading?.fuelLiters, "L")}
        />
        <Detail
          label="Temperature"
          value={number(reading?.temperatureC, "°C")}
          icon={<FiThermometer />}
        />
        <Detail
          label="Sensor battery"
          value={
            reading?.sensorBatteryMv
              ? `${(reading.sensorBatteryMv / 1000).toFixed(2)} V`
              : "Not reported"
          }
          icon={<FiBattery />}
        />
      </div>
      <div className="space-y-2 border-t border-[var(--st-line,#e3e8f0)] pt-4">
        <Info
          label="BLE MAC"
          value={sensor.bleMacAddress || reading?.sensorMac || "Not configured"}
        />
        <Info
          label="Gateway"
          value={sensor.gatewayDeviceName || "Not configured"}
        />
        <Info
          label="Raw level"
          value={
            reading?.rawLevel == null
              ? "Not reported"
              : `${reading.rawLevel} / ${sensor.fuelMeasurementRange ?? 4095}`
          }
        />
        <Info
          label="Tank capacity"
          value={number(sensor.tankCapacityLiters, "L")}
        />
        <Info label="Last report" value={relativeTime(reading?.receivedAt)} />
      </div>
      <div className="border-t border-[var(--st-line,#e3e8f0)] pt-4">
        <div className="mb-3 text-[12.5px] font-bold uppercase text-[var(--st-secondary)]">
          Latest 24 readings
        </div>
        {history.length ? (
          <div className="flex h-24 items-end gap-1">
            {history
              .slice()
              .reverse()
              .slice(-40)
              .map((item, index) => (
                <div
                  key={`${item.receivedAt}-${index}`}
                  className="min-w-1 flex-1 rounded-t bg-[#20a89f]"
                  style={{ height: `${Math.max(3, item.fuelLevelPct ?? 0)}%` }}
                  title={`${item.fuelLevelPct?.toFixed(1) ?? "-"}%`}
                />
              ))}
          </div>
        ) : (
          <div className="rounded-md bg-[var(--st-soft)] p-4 text-center text-[12.5px] text-[var(--st-muted)]">
            No readings in the last 24 hours.
          </div>
        )}
      </div>
    </div>
  );
}

function Detail({
  label,
  value,
  icon,
}: {
  label: string;
  value: string;
  icon?: React.ReactNode;
}) {
  return (
    <div className="bg-[var(--st-surface)] p-3">
      <div className="flex items-center gap-1 text-[12.5px] font-bold uppercase text-[var(--st-muted)]">
        {icon}
        {label}
      </div>
      <div className="mt-1 text-sm font-extrabold text-[var(--st-ink)]">{value}</div>
    </div>
  );
}
function Info({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex items-start justify-between gap-4 text-xs">
      <span className="text-[var(--st-muted)]">{label}</span>
      <strong className="max-w-[210px] text-right text-[var(--st-ink)]">
        {value}
      </strong>
    </div>
  );
}
function EmptyState() {
  return (
    <div className="grid min-h-72 place-items-center p-8 text-center">
      <div>
        <span className="mx-auto grid h-12 w-12 place-items-center rounded-full bg-[var(--st-blue-soft)] text-[var(--st-blue,#1d4ed8)]">
          <FiDroplet size={22} />
        </span>
        <h2 className="mt-3 text-sm font-extrabold text-[var(--st-ink)]">
          No fuel sensors assigned
        </h2>
        <p className="mt-1 max-w-xs text-xs leading-5 text-[var(--st-muted)]">
          Ask an administrator to add an Escort TD-BLE sensor and assign its
          gateway tracker.
        </p>
      </div>
    </div>
  );
}
function number(value?: number | null, suffix = "") {
  return value == null
    ? "Not reported"
    : `${value.toFixed(1)} ${suffix}`.trim();
}
function isFresh(value?: string | null) {
  if (!value) return false;
  const age = Date.now() - new Date(value).getTime();
  return Number.isFinite(age) && age >= -30_000 && age < 5 * 60 * 1000;
}
function relativeTime(value?: string | null) {
  if (!value) return "Never";
  const seconds = Math.max(
    0,
    Math.floor((Date.now() - new Date(value).getTime()) / 1000),
  );
  if (seconds < 60) return `${seconds}s ago`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m ago`;
  if (seconds < 86400) return `${Math.floor(seconds / 3600)}h ago`;
  return `${Math.floor(seconds / 86400)}d ago`;
}
