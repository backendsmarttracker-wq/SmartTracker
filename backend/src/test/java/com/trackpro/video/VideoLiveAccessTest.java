package com.trackpro.video;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoLiveAccessTest {
    @Test void signedMediaGrantsAreBoundToViewerActorExpiryAndProcess(){
        var tokens=new VideoLiveTokens();UUID viewer=UUID.randomUUID(),actor=UUID.randomUUID();String token=tokens.issue(viewer,actor,1000);
        assertTrue(tokens.valid(token,viewer,actor,1001));assertFalse(tokens.valid(token,UUID.randomUUID(),actor,1001));assertFalse(tokens.valid(token,viewer,UUID.randomUUID(),1001));
        assertFalse(tokens.valid(token,viewer,actor,1300));assertFalse(new VideoLiveTokens().valid(token,viewer,actor,1001));assertFalse(tokens.valid("9999999999999.invalid",viewer,actor,1001));assertFalse(tokens.valid(null,viewer,actor,1001));
    }
    @Test void playlistsKeepTokensOnVariantsSegmentsAndInitializationButNeverPermitOtherOrigins(){
        String playlist="#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\nseg_1.ts\n";
        String rewritten=VideoLiveProxy.rewrite(playlist,"signed.value");assertTrue(rewritten.contains("URI=\"init.mp4?token=signed.value\""));assertTrue(rewritten.contains("seg_1.ts?token=signed.value"));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->VideoLiveProxy.rewrite("#EXTM3U\nhttps://example.test/leak.ts\n","secret"));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->VideoLiveProxy.rewrite("#EXTM3U\n../seg.ts\n","secret"));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->VideoLiveProxy.rewrite("not a playlist","secret"));
    }
}
