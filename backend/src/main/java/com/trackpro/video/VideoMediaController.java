package com.trackpro.video;

import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/video")
public class VideoMediaController {
    private final VideoMediaService media;
    public VideoMediaController(VideoMediaService media){this.media=media;}
    @GetMapping("/media/{id}/link") public ResponseEntity<VideoMediaService.Link> link(@PathVariable UUID id,@RequestParam(defaultValue="false") boolean download){return ResponseEntity.ok().header("Cache-Control","private, no-store").body(download?media.link(id,true):media.link(id));}
    @GetMapping("/media/{id}") public VideoMediaService.Summary summary(@PathVariable UUID id){return media.summary(id);}
    @GetMapping("/media/{id}/family") public java.util.List<VideoMediaService.Summary> family(@PathVariable UUID id){return media.family(id);}
    public record Hold(boolean enabled,String reason){}
    @PutMapping("/media/{id}/legal-hold") public VideoMediaService.Summary hold(@PathVariable UUID id,@RequestBody Hold request){return media.hold(id,request.enabled(),request.reason());}
}
