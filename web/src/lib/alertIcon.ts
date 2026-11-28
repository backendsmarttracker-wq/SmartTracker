import type { IconType } from "react-icons";
import { FiCalendar, FiActivity, FiAlertOctagon, FiAlertTriangle, FiBatteryCharging, FiBell, FiDroplet, FiKey, FiLock, FiMapPin, FiNavigation, FiPower, FiShield, FiThermometer, FiTool, FiTruck, FiVideo, FiWifiOff, FiZap, FiZapOff } from "react-icons/fi";

const ICONS: Record<string, IconType> = {
  OVERSPEED: FiNavigation, HARSH_BRAKE: FiActivity, HARSH_ACCEL: FiActivity, HARSH_CORNERING: FiActivity, CRASH: FiAlertOctagon, IMPACT: FiAlertOctagon,
  GEOFENCE_ENTER: FiMapPin, GEOFENCE_EXIT: FiMapPin, POI_ENTER: FiMapPin, POI_EXIT: FiMapPin,
  IDLE_EXCEEDED: FiKey, IGNITION_ON: FiKey, IGNITION_OFF: FiKey, IGNITION_ANOMALY: FiKey, UNEXPECTED_MOVEMENT: FiTruck, TOWING: FiTruck,
  VIBRATION_SHOCK: FiShield, SOS: FiAlertTriangle, DOOR_OPEN: FiLock, DEVICE_TAMPER: FiShield, ANTENNA_CUT: FiShield,
  POWER_CUT: FiZapOff, POWER_RESTORED: FiZap, LOW_EXTERNAL_BATTERY: FiBatteryCharging, LOW_INTERNAL_BATTERY: FiBatteryCharging,
  GPS_SIGNAL_LOSS: FiWifiOff, LOW_GPS_SIGNAL: FiWifiOff, GPS_JAMMING: FiWifiOff, DEVICE_OFFLINE: FiPower,
  DASHCAM_ALERT: FiVideo, SERVICE_DUE: FiTool, LICENCE_EXPIRY: FiCalendar, LICENCE_RENEWAL_FAILED: FiCalendar, TEMPERATURE_ALERT: FiThermometer, WEIGHT_LOAD_CHANGE: FiTruck, LOW_FUEL: FiDroplet, FUEL_DRAINAGE: FiDroplet,
};

/** Icon for an alert type; unknown types fall back to a bell. */
export function alertIcon(type: unknown): IconType {
  if (String(type ?? "").toUpperCase().startsWith("VIDEO_")) return FiVideo;
  return ICONS[String(type ?? "").trim().toUpperCase()] ?? FiBell;
}
