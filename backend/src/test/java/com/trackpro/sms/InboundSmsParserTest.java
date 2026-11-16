package com.trackpro.sms;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.sms.dto.DeviceStatusReply;
import org.junit.jupiter.api.Test;

class InboundSmsParserTest {

    private final InboundSmsParser parser = new InboundSmsParser();

    @Test
    void parsesMc20GoogleMapsStatusReply() {
        String reply = """
                <07-30
                11:40>http://maps.google.com/maps?q=+6.653563,+3.337887
                IMEI:357445101467641
                IMSI:621300695027930
                Basic information
                Version:YT_MC20_ST_621_V6.21_20250826
                RSSI_LEVEL:64
                APN:web.gprs.mtnnigeria.net
                IP:api.smarttracker.cloud
                PORT:5023
                PROTOCOL:TCP/IP
                GPS information
                GPS moving report intervals:10sec
                Static report intervals:300sec
                GPS:FIXED
                GPS Satellites:9
                BAT VOL:12.6
                """;

        DeviceStatusReply parsed = parser.parse(reply, "Concox");

        assertThat(parsed.latitude()).isEqualTo(6.653563);
        assertThat(parsed.longitude()).isEqualTo(3.337887);
        assertThat(parsed.gpsFixed()).isTrue();
        assertThat(parsed.gsmSignalBars()).isEqualTo(64);
        assertThat(parsed.batteryPercent()).isNull();
        assertThat(parsed.batteryVoltageMv()).isEqualTo(12600);
    }
}
