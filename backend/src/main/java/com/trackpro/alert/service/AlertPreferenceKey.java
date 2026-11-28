package com.trackpro.alert.service;

import com.trackpro.alert.AlertType;

/** Keys shared with the existing alert-preference form. Unknown kinds never imply opt-in. */
public final class AlertPreferenceKey {
    private AlertPreferenceKey(){}
    public static String of(AlertType type){if(type.name().startsWith("VIDEO_")||type==AlertType.DASHCAM_ALERT)return "dashcam";return switch(type){
        case OVERSPEED->"overspeed";case HARSH_ACCEL->"acceleration";case HARSH_BRAKE->"braking";case HARSH_CORNERING->"cornering";
        case LOW_FUEL,FUEL_DRAINAGE->"fuelTheft";case GEOFENCE_ENTER,GEOFENCE_EXIT,POI_ENTER,POI_EXIT->"geofence";
        case LOW_INTERNAL_BATTERY->"deviceLowBattery";case LOW_EXTERNAL_BATTERY->"vehicleBatteryLimit";
        case GPS_SIGNAL_LOSS,LOW_GPS_SIGNAL,GPS_JAMMING->"gpsSignalLoss";case POWER_CUT->"powerCut";case ANTENNA_CUT->"antennaTamper";
        case CRASH,IMPACT->"crash";case UNEXPECTED_MOVEMENT->"unexpectedMovement";case SOS->"sos";
        case SERVICE_DUE->"serviceDue";case TEMPERATURE_ALERT->"temperature";case WEIGHT_LOAD_CHANGE->"weightLoad";
        case IDLE_EXCEEDED->"idling";case IGNITION_ON,IGNITION_OFF,IGNITION_ANOMALY->"ignition";
        case VIBRATION_SHOCK->"vibrationShock";case DOOR_OPEN->"doorIntrusion";
        case LICENCE_EXPIRY,LICENCE_RENEWAL_FAILED->"licenceExpiry";
        case DEVICE_TAMPER->"antennaTamper";case TOWING->"unexpectedMovement";case POWER_RESTORED->"powerCut";case DEVICE_OFFLINE->"gpsSignalLoss";
        default->null;
    };}
    public static String module(AlertType type){if(type.name().startsWith("VIDEO_"))return "video";return switch(type){case LOW_FUEL,FUEL_DRAINAGE,FUEL_REFUEL->"fuel";case DASHCAM_ALERT->"video";default->"control";};}
}
