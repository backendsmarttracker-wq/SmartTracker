package com.trackpro.sms.dto;

public record DeviceStatusReply(
        Double latitude,
        Double longitude,
        Integer speedKmh,
        Boolean ignitionOn,
        Integer batteryPercent,
        Integer batteryVoltageMv,
        Integer gsmSignalBars,
        Boolean gpsFixed,
        String rawText
) {}
