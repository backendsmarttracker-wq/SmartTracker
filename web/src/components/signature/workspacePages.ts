/** Small route metadata stays eager; feature implementations load only for their own page. */
const operations = new Set(["sims", "job-cards", "downtime", "faults", "parts", "fuel-cards", "calibration", "camera-data", "storage", "maintenance-settings", "fuel-rules", "video-rules", "roles", "modules"]);
export const reportKinds: Record<string, { kind: string; label: string }[]> = {
  refuels: [{ kind: "fuel-refuels", label: "Refuels" }],
  drains: [{ kind: "fuel-drains", label: "Drains & theft" }],
  consumption: [{ kind: "fuel-consumption", label: "By vehicle" }, { kind: "fuel-drivers", label: "By driver" }, { kind: "fuel-forecast", label: "Range forecast" }],
  "fuel-reports": [{ kind: "fuel-consumption", label: "Consumption" }, { kind: "fuel-refuels", label: "Refuels" }, { kind: "fuel-drains", label: "Drains & theft" }, { kind: "fuel-trips", label: "Trip fuel efficiency" }],
  "video-analytics": [{ kind: "video-analytics", label: "Analytics" }],
  "video-reports": [{ kind: "video-events", label: "Events" }, { kind: "video-analytics", label: "By camera" }],
  "maintenance-reports": [{ kind: "maintenance-history", label: "Work orders" }],
  "maintenance-alerts": [{ kind: "maintenance-due", label: "Due work orders" }],
  "sms-reports": [{ kind: "sms-delivery", label: "Delivery" }],
};
export function isOperationsPage(id: string) { return operations.has(id); }
export function isReportWorkspace(id: string) { return Boolean(reportKinds[id]); }
