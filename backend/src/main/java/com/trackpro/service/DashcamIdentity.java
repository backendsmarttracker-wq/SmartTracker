package com.trackpro.service;

import com.trackpro.model.DeviceEntity;

public final class DashcamIdentity {
    private DashcamIdentity() { }

    public static String providerUniqueId(DeviceEntity device) {
        String cameraId = digits(device.getSerialNo());
        if (cameraId != null) return cameraId;

        String imei = digits(device.getImei());
        if (imei != null) return imei;

        throw new IllegalArgumentException("Dashcam requires a numeric camera ID or IMEI");
    }

    private static String digits(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        return normalized.matches("[0-9]{6,20}") ? normalized : null;
    }
}
