package com.trackpro;

import com.trackpro.exception.BadRequestException;
import com.trackpro.service.DeviceCommandService;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Custom commands: harmless queries pass; engine, server, APN, password, lock and factory commands are refused. */
class DeviceCommandServiceTest {
    static void validate(String text) throws Exception {
        Method method = DeviceCommandService.class.getDeclaredMethod("validateCustom", String.class);
        method.setAccessible(true);
        try { method.invoke(null, text); }
        catch (java.lang.reflect.InvocationTargetException failure) { throw (Exception) failure.getCause(); }
    }

    @Test void harmlessQueriesAreAllowed() throws Exception {
        for (String ok : List.of("WHERE#", "STATUS#", "PARAM#", "SERVER#", "VERSION#", "TIMER,10,300#", "getgps", "getparam 2004", "RESET#"))
            validate(ok);
    }

    @Test void dangerousCommandsAreRefused() {
        for (String bad : List.of("RELAY,1#", "setdigout 1", "LOCKIP#", "FACTORY#", "SERVER,1,evil.example,5023,0#",
                "APN,internet#", "setparam 2004:evil.example", "ADMINIP123456 1.2.3.4 5023", "PASSWORD,123456,654321#", "", "x".repeat(161)))
            assertThrows(BadRequestException.class, () -> validate(bad), bad);
    }

    @Test void everyPresetHasACommandForBothProtocols() {
        for (var preset : DeviceCommandService.PRESETS) {
            assertFalse(preset.gt06().isBlank(), preset.id());
            assertFalse(preset.teltonika().isBlank(), preset.id());
        }
    }
}
