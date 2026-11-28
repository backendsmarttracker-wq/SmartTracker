package com.trackpro.video;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/video")
public class VideoHubController {
    private final VideoHubService hub;
    public VideoHubController(VideoHubService hub){this.hub=hub;}
    @GetMapping("/cameras") public List<VideoHubService.Camera> cameras(@RequestParam(required=false,name="organisationId") List<UUID> accounts){return hub.cameras(accounts);}
    @GetMapping("/cameras/{id}/summary") public Map<String,Object> summary(@PathVariable UUID id){return hub.summary(id);}
    @GetMapping("/cameras/{id}/usage") public Map<String,Object> usage(@PathVariable UUID id){return hub.usage(id);}
    @GetMapping("/cameras/{id}/evidence") public List<VideoMediaService.Summary> evidence(@PathVariable UUID id,@RequestParam(required=false) UUID event,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return hub.evidence(id,event,limit,offset);}
    @GetMapping("/cameras/{id}/report") public Map<String,Object> report(@PathVariable UUID id,@RequestParam Instant from,@RequestParam Instant to){return hub.report(id,from,to);}
}
