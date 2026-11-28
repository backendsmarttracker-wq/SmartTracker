package com.trackpro.video;

import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/video/live")
public class VideoLiveController {
    private final VideoLiveSessions sessions;private final VideoLiveProxy proxy;
    public VideoLiveController(VideoLiveSessions sessions,VideoLiveProxy proxy){this.sessions=sessions;this.proxy=proxy;}
    public record Start(UUID deviceId,Integer channel,String quality){}
    @PostMapping public VideoLiveSessions.View start(@RequestBody Start request){if(request.deviceId()==null||request.channel()==null||request.quality()==null)throw new com.trackpro.exception.BadRequestException("Choose a camera, channel and quality");return sessions.start(request.deviceId(),request.channel(),request.quality());}
    @PostMapping("/{viewer}/heartbeat") public VideoLiveSessions.View heartbeat(@PathVariable UUID viewer){return sessions.view(viewer,true);}
    @GetMapping("/{viewer}") public VideoLiveSessions.View status(@PathVariable UUID viewer){return sessions.view(viewer,false);}
    @DeleteMapping("/{viewer}") public void stop(@PathVariable UUID viewer){proxy.close(viewer);sessions.stop(viewer);}
    @GetMapping("/{viewer}/hls/{file}") public ResponseEntity<byte[]> hls(@PathVariable UUID viewer,@PathVariable String file,@RequestParam String token){return proxy.hls(viewer,token,file);}
    @PostMapping(value="/{viewer}/whep",consumes="application/sdp") public ResponseEntity<byte[]> whep(@PathVariable UUID viewer,@RequestParam String token,@RequestBody byte[] offer){return proxy.whep(viewer,token,offer);}
    @PatchMapping(value="/{viewer}/whep/{resource}",consumes="application/trickle-ice-sdpfrag") public ResponseEntity<byte[]> ice(@PathVariable UUID viewer,@PathVariable UUID resource,@RequestParam String token,@RequestHeader(value="If-Match",required=false) String match,@RequestBody byte[] body){return proxy.ice(viewer,token,resource,match,body);}
    @DeleteMapping("/{viewer}/whep/{resource}") public ResponseEntity<byte[]> remove(@PathVariable UUID viewer,@PathVariable UUID resource,@RequestParam String token){return proxy.remove(viewer,token,resource);}
}
