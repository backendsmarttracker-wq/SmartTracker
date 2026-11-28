"use client";
import dynamic from "next/dynamic";
import FleetKpis from "./FleetKpis";
import { cleanSim } from "@/lib/simText";
import Link from "next/link";
import { useState } from "react";
import StatusBadge from "./StatusBadge";
import DataTable, { type Column } from "./DataTable";
import { isOperationsPage, isReportWorkspace } from "./workspacePages";
import PageHeader from "./PageHeader";
import { pageById } from "./navigation";
import Icon from "./Icon";
import { read, textOf, vehicleName, type DataRow } from "./data";
import { useWorkspace } from "./WorkspaceContext";
export const HubOverview = dynamic(() => import("./HubOverview"), { loading: () => <div className="st-card st-card-body" role="status">Loading overview…</div> });
const LoadingPage = () => <div className="st-card st-card-body" role="status">Loading page…</div>;
const LicenceWorkspace = dynamic(() => import("./LicenceWorkspace"), { loading: LoadingPage });
const VideoEvents = dynamic(() => import("./VideoEvents"), { loading: LoadingPage });
const VideoWorkspace = dynamic(() => import("./VideoWorkspace"), { loading: LoadingPage });
const OperationsPage = dynamic(() => import("./OperationsPage"), { loading: LoadingPage });
const ReportWorkspace = dynamic(() => import("./ReportWorkspace"), { loading: LoadingPage });
const ResetHub = dynamic(() => import("./ResetHub"), { loading: LoadingPage });
const ScheduledReports = dynamic(() => import("./ScheduledReports"), { loading: LoadingPage });
const FleetRegister = dynamic(() => import("./FleetRegister"), { loading: LoadingPage });
const AlertRulesWorkspace = dynamic(() => import("./AlertRulesWorkspace"), { loading: LoadingPage });
const FuelSetupWorkspace = dynamic(() => import("./FuelSetupWorkspace"), { loading: LoadingPage });
const FuelEventsWorkspace = dynamic(() => import("./FuelEventsWorkspace"), { loading: LoadingPage });
const deviceColumns: Column[] = [
  {
    key: "vehiclePlate",
    label: "Vehicle",
    render: (row) => <strong>{vehicleName(row)}</strong>,
  },
  { key: "imei", label: "IMEI" },
  { key: "deviceType", label: "Device type", render: row => String(row.model || row.deviceType || "—") },
  {
    key: "simNumber",
    label: "SIM card",
    sortable: false,
    render: (row) => cleanSim(String(read(row, "simNumber", "simCard") ?? "")) || "—",
  },
  { key: "organisationName", label: "Account" },
  { key: "status", label: "Status", render: (row) => <StatusBadge value={read(row, "status")} /> },
  {
    key: "createdAt",
    label: "Registered",
    render: (row) =>
      row.createdAt
        ? new Date(String(row.createdAt)).toLocaleDateString()
        : "—",
  },
];
const cameraColumns: Column[] = [
  {
    key: "vehiclePlate",
    label: "Vehicle",
    render: (row) => <strong>{vehicleName(row)}</strong>,
  },
  { key: "name", label: "Camera" },
  {
    key: "deviceId",
    label: "Device ID",
    render: (row) => textOf(read(row, "deviceId", "imei", "serialNo")),
  },
  { key: "status", label: "Connection", render: (row) => <StatusBadge value={read(row, "status")} /> },
  { key: "channels", label: "Channels", numeric: true },
];
const placeColumns: Column[] = [
  { key: "name", label: "Name" },
  { key: "category", label: "Category" },
  { key: "location", label: "Location" },
  { key: "radiusM", label: "Radius (m)", numeric: true },
  {
    key: "active",
    label: "Status",
    render: (row) => (row.active === true ? "Active" : "Inactive"),
  },
];
const maintenanceColumns: Column[] = [
  {
    key: "vehiclePlate",
    label: "Vehicle",
    render: (row) =>
      textOf(read(row, "vehiclePlate", "deviceName", "deviceId")),
  },
  {
    key: "task",
    label: "Service",
    render: (row) => textOf(read(row, "task", "title", "name", "serviceType")),
  },
  { key: "dueDate", label: "Due date" },
  { key: "status", label: "Status", render: (row) => <StatusBadge value={read(row, "status")} /> },
  { key: "cost", label: "Cost", numeric: true },
];
const sensorColumns: Column[] = [
  {
    key: "vehiclePlate",
    label: "Vehicle",
    render: (row) => <strong>{vehicleName(row)}</strong>,
  },
  { key: "imei", label: "Tracker" },
  { key: "gatewayDeviceName", label: "Linked vehicle" },
  { key: "tankCapacityLiters", label: "Tank (L)", numeric: true },
  { key: "fuelMeasurementRange", label: "Measurement range", numeric: true },
  { key: "status", label: "Status", render: (row) => <StatusBadge value={read(row, "status")} /> },
];
const configs: Record<
  string,
  {
    endpoint: string;
    columns: Column[];
    serverPaged?: boolean;
    scoped?: boolean;
    deviceRows?: boolean;
    rowFilter?: (row: DataRow) => boolean;
  }
> = {
  vehicles: {
    endpoint: "/api/devices?kind=vehicles",
    columns: deviceColumns,
    serverPaged: true,
    deviceRows: true,
  },
  devices: {
    endpoint: "/api/devices",
    columns: deviceColumns,
    serverPaged: true,
    deviceRows: true,
  },
  "device-reports": {
    endpoint: "/api/devices",
    columns: deviceColumns,
    serverPaged: true,
    deviceRows: true,
  },
  sensors: {
    endpoint: "/api/devices?kind=sensors",
    columns: sensorColumns,
    deviceRows: true,
    scoped: true,
    serverPaged: true,
  },
  cameras: {
    endpoint: "/api/dashcams",
    columns: cameraColumns,
    deviceRows: true,
  },
  pois: { endpoint: "/api/live-tracking?tab=landmark", columns: placeColumns },
  "service-history": {
    endpoint: "/api/maintenance",
    columns: maintenanceColumns,
    serverPaged: true,
  },
};
const useful: Record<string, { label: string; href: string }> = {
  fuel: { label: "View fuel monitoring", href: "/app/fuel-monitoring" },
  video: { label: "View streams", href: "/app/cctv" },
  maintenance: { label: "View work orders", href: "/app/maintenance" },
  reports: { label: "View reports", href: "/app/reports" },
  control: { label: "View devices", href: "/app/devices-mgmt" },
  admin: { label: "View administration", href: "/admin/overview" },
};
export default function RecordsPage({ id }: { id: string }) {
  const page = pageById(id)!;
  const { admin } = useWorkspace();
  const config = configs[id];
  const [revision, setRevision] = useState(0);
  if (!page) return null;
  if ((id === "vehicles" || id === "devices") && !page.admin) return <FleetRegister mode={id} columns={deviceColumns} />;
  if (id === "licence-consumption") return <LicenceWorkspace mode="consumption" />;
  if (id === "licence-catalogue") return <LicenceWorkspace mode="catalogue" />;
  if(id==="reset")return <ResetHub/>;
  if (id === "alert-rules") return <AlertRulesWorkspace />;
  if (id === "sensors") return <FuelSetupWorkspace />;
  if (id === "refuels" || id === "drains") return <FuelEventsWorkspace drains={id === "drains"} />;
  if (id === "fuel-rules") return <AlertRulesWorkspace pageId={id} initialCategory="Fuel & sensors" />;
  if (id === "video-rules") return <AlertRulesWorkspace pageId={id} initialCategory="Video" />;
  if (page.hub === "video") return <VideoWorkspace id={id} />;
  if(id==="maintenance-delivery")return <ScheduledReports maintenance/>;
  if (isOperationsPage(id)) return <OperationsPage id={id} />;
  if (isReportWorkspace(id)) return <ReportWorkspace id={id} />;
  if (id === "video-events" || id === "incidents")
    return <VideoEvents priority={id === "incidents"} />;
  if (id.endsWith("overview")) return <HubOverview id={id} />;
  return (
    <>
      <PageHeader
        page={page}
        onRefresh={config ? () => setRevision((value) => value + 1) : undefined}
        tenant={Boolean(config?.serverPaged || config?.scoped) && !page.admin}
      />
      {(id === "vehicles" || id === "devices") && !page.admin && <FleetKpis mode={id} />}
      {config ? (
        <DataTable
          key={id + revision}
          id={id}
          importEndpoint={(id === "vehicles" || id === "devices") && !page.admin ? "/api/devices/import" : undefined}
          {...config}
          actions={
            (id === "vehicles" || id === "devices") && admin ? (
              <Link href="/admin/devices" className="st-button">
                Manage devices
              </Link>
            ) : undefined
          }
        />
      ) : (
        <section className="st-card">
          <div className="st-empty">
            <Icon name={page.icon} size={30} />
            <h2 className="st-unavailable-title">
              {page.title} is not available in this release
            </h2>
            <p>This module is awaiting implementation.</p>
            {page.hub && (
              <Link className="st-button" href={useful[page.hub].href}>
                {useful[page.hub].label}
              </Link>
            )}
          </div>
        </section>
      )}
    </>
  );
}
