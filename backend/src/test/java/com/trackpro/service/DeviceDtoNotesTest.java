package com.trackpro.service;

import com.trackpro.model.DeviceEntity;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Device rows carry stored notes so the edit dialog shows and saves the real value. */
class DeviceDtoNotesTest {
    @Test void deviceRowsIncludeStoredNotes(){
        var device=new DeviceEntity();device.setImei("861000000000009");device.setName("Truck 9");device.setNotes("Spare key at depot");
        assertEquals("Spare key at depot",DeviceService.toDto(device).notes());
        device.setNotes(null);assertNull(DeviceService.toDto(device).notes());
    }
}
