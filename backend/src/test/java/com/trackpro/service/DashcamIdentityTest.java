package com.trackpro.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.trackpro.model.DeviceEntity;
import org.junit.jupiter.api.Test;

class DashcamIdentityTest {
    @Test
    void usesMettaXCameraIdForJt808Identity() {
        DeviceEntity device = device("868628072025645", "628072025645");

        assertEquals("628072025645", DashcamService.gatewayUniqueId(device));
    }

    @Test
    void fallsBackToImeiWhenCameraIdIsMissing() {
        DeviceEntity device = device("868628072025645", null);

        assertEquals("868628072025645", DashcamService.gatewayUniqueId(device));
    }

    @Test
    void rejectsMissingNumericIdentity() {
        DeviceEntity device = device("not-an-imei", "camera-id");

        assertThrows(IllegalArgumentException.class, () -> DashcamService.gatewayUniqueId(device));
    }

    private static DeviceEntity device(String imei, String cameraId) {
        DeviceEntity device = new DeviceEntity();
        device.setImei(imei);
        device.setSerialNo(cameraId);
        return device;
    }
}
