package com.trackpro.video;

import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.*;

/** SD playback uses the same licensed, signed viewing admission as live video. */
@RestController @RequestMapping("/api/v1/video/playback")
public class VideoPlaybackController {
    private final VideoLiveSessions sessions;private final ObjectProvider<VideoLiveManager> manager;
    public VideoPlaybackController(VideoLiveSessions sessions,ObjectProvider<VideoLiveManager> manager){this.sessions=sessions;this.manager=manager;}
    public record Start(UUID deviceId,UUID resourceId,String quality){}
    public record Control(String action,Instant seekTime){}
    @PostMapping public VideoLiveSessions.View start(@RequestBody Start request){if(request.deviceId()==null||request.resourceId()==null||request.quality()==null)throw new com.trackpro.exception.BadRequestException("Choose a camera, recording and quality");return sessions.playback(request.deviceId(),request.resourceId(),request.quality());}
    @PostMapping("/{viewer}/control") public RecorderCommandService.Result control(@PathVariable UUID viewer,@RequestBody Control request){if(request.action()==null)throw new com.trackpro.exception.BadRequestException("Choose a playback action");var active=manager.getIfAvailable();if(active==null)throw new com.trackpro.exception.BadRequestException("Video playback service is disabled");return active.playbackControl(viewer,request.action(),request.seekTime());}
}
