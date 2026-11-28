package com.trackpro.video;
import com.trackpro.alert.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class VideoEventTypesTest {
    @Test void reservedDmsCodesNeedAnExplicitProfileAndUnknownBytesCannotBecomeSevereAlarms(){assertEquals("UNKNOWN_DMS",VideoEventTypes.protocol("DMS",8,"STANDARD"));assertEquals("SEATBELT",VideoEventTypes.protocol("DMS",8,"METTAX"));var unknown=VideoEventTypes.of(VideoEventTypes.protocol("ADAS",255,"STANDARD"));assertEquals(AlertSeverity.LOW,unknown.severity());assertFalse(unknown.actionable());}
    @Test void emergencyDriverAndCameraHealthEventsMapToTheExistingAlertPipeline(){assertEquals(AlertType.SOS,VideoEventTypes.of("panic").alert());assertEquals(AlertSeverity.CRITICAL,VideoEventTypes.of("FORWARD_COLLISION").severity());assertEquals(AlertType.VIDEO_PHONE_USE,VideoEventTypes.of("PHONE_CALL").alert());assertEquals("Camera health",VideoEventTypes.of("STORAGE_FAILURE").category());assertFalse(VideoEventTypes.of("PHONE_USE_END").actionable());}
}
