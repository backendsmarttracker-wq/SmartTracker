package com.trackpro.video;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class VideoVendorSyncTest {
    VideoVendorTestFixture f;VideoVendorHttp http;VideoVendorSync sync;
    @BeforeEach void setup()throws Exception{f=new VideoVendorTestFixture();f.setup("GENERIC");http=mock(VideoVendorHttp.class);sync=new VideoVendorSync(f.db.jdbc,f.vendors,http,f.db.json,f.cipher,f.transactions);}
    @AfterEach void close(){sync.close();f.close();}
    VideoVendorHttp.Response page(String cursor){var json=f.db.json.createObjectNode();json.putArray("events");if(cursor!=null)json.put("next_cursor",cursor);return new VideoVendorHttp.Response(200,json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void cappedPullsResumeTheSameWindowAndNeverAdvanceTheCompletedWatermarkPrematurely()throws Exception{Instant from=Instant.now().minusSeconds(3600),to=Instant.now().minusSeconds(10);sync.request(f.connection,from,to);when(http.json(anyString(),anySet(),anyMap())).thenReturn(page("c1"),page("c2"),page("c3"),page(null));assertTrue(sync.runOne());var partial=f.vendors.connection(f.connection);assertEquals("c3",partial.get("sync_cursor"));assertNull(partial.get("completed_to"));assertEquals(from.toEpochMilli(),VideoVendorService.at(partial.get("sync_from")).toEpochMilli());f.db.jdbc.update("UPDATE video_vendor_connections SET next_sync_at=CURRENT_TIMESTAMP");assertTrue(sync.runOne());var done=f.vendors.connection(f.connection);assertNull(done.get("sync_cursor"));assertEquals(to.toEpochMilli(),VideoVendorService.at(done.get("completed_to")).toEpochMilli());var urls=org.mockito.ArgumentCaptor.forClass(String.class);verify(http,times(4)).json(urls.capture(),anySet(),anyMap());assertTrue(urls.getAllValues().get(3).contains("cursor=c3"));}
    @Test void nonAdvancingPaginationFailsWithoutSkippingAWindow()throws Exception{sync.request(f.connection,Instant.now().minusSeconds(3600),Instant.now().minusSeconds(10));when(http.json(anyString(),anySet(),anyMap())).thenReturn(page("same"),page("same"));assertTrue(sync.runOne());var row=f.vendors.connection(f.connection);assertEquals("same",row.get("sync_cursor"));assertNull(row.get("completed_to"));assertNotNull(row.get("last_error"));}
    @Test void disjointManualWindowsNeverSkipAnUnprovenGap(){Instant previous=Instant.parse("2026-01-01T00:00:00Z");var window=new VideoVendorSync.Window(previous.plusSeconds(86400),previous.plusSeconds(172800),null);assertEquals(previous,VideoVendorSync.watermark(previous,window));assertThrows(com.trackpro.exception.BadRequestException.class,()->VideoVendorSync.window(Map.of(),previous,previous.plusSeconds(32L*86400),Instant.now()));}
}
