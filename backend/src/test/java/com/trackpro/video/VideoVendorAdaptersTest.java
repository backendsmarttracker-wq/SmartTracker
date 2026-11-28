package com.trackpro.video;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class VideoVendorAdaptersTest {
    ObjectMapper json=new ObjectMapper();
    @Test void cmsFieldProfilesKeepIdentityTimeAndUnknownEventsWithoutGuessingCollisions(){for(String vendor:List.of("HOWEN","STREAMAX","HIKVISION","TELTONIKA")){var node=json.createObjectNode().put("AlarmGuid","fixture-event").put("DevIDNO","terminal-1").put("EventType","not-a-known-alarm").put("time",Instant.now().minusSeconds(10).toString()).put("MediaUrl","https://cdn.example/clip.mp4");var event=VideoVendorAdapters.event(vendor,node);assertEquals("UNKNOWN_VENDOR",event.type());assertEquals("terminal-1",event.deviceKey());assertEquals("fixture-event",event.externalId());}var blackvue=json.createObjectNode().put("filename","20261128_120000_EF.mp4").put("imei","device").put("time",Instant.now().toString());assertEquals("UNKNOWN_VENDOR",VideoVendorAdapters.event("BLACKVUE",blackvue).type());}
    @Test void requiredSourceTimestampsAndPaginationCannotSilentlyAdvanceAWindow()throws Exception{var missing=json.createObjectNode().put("id","id").put("imei","device");assertThrows(IllegalArgumentException.class,()->VideoVendorAdapters.event("GENERIC",missing));assertThrows(IllegalArgumentException.class,()->VideoVendorAdapters.page("GENERIC",json.readTree("{\"events\":[],\"has_more\":true}")));var page=VideoVendorAdapters.page("SAMSARA",json.readTree("{\"data\":[],\"pagination\":{\"hasNextPage\":true,\"endCursor\":\"next\"}}"));assertFalse(page.complete());assertEquals("next",page.next());}
    @Test void onlyPublicPinnedIpv4AndExactHttpsHostsAreAllowed()throws Exception{for(String address:List.of("127.0.0.1","10.1.2.3","169.254.169.254","192.168.1.1","100.64.0.1","198.18.0.1","0.0.0.0","::1","2001:4860:4860::8888"))assertFalse(VideoVendorHttp.publicAddress(InetAddress.getByName(address)),address);assertTrue(VideoVendorHttp.publicAddress(InetAddress.getByName("8.8.8.8")));for(String url:List.of("http://cdn.example/file","https://cdn.example@127.0.0.1/file","https://cdn.example:8443/file","https://other.example/file","https://cdn.example/file#fragment"))assertThrows(IllegalArgumentException.class,()->VideoVendorHttp.validate(url,Set.of("cdn.example")));assertEquals("cdn.example",VideoVendorHttp.validate("https://cdn.example/file?signature=hidden",Set.of("cdn.example")).getHost());}
}
