package com.trackpro.video;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/video")
public class VideoEventController {
    private final VideoEventOperations events;
    public VideoEventController(VideoEventOperations events){this.events=events;}
    @GetMapping("/cameras/{device}/events") public VideoEventOperations.Page list(@PathVariable UUID device,@RequestParam(required=false) String state,@RequestParam(required=false) String search,@RequestParam(required=false) Instant from,@RequestParam(required=false) Instant to,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="false") boolean priority){return events.events(device,state,search,from,to,limit,offset,priority);}
    public record Handle(List<UUID> ids,String state,String note){}
    @PostMapping("/cameras/{device}/events/handle") public Map<String,Integer> handle(@PathVariable UUID device,@RequestBody Handle request){return Map.of("changed",events.handle(device,request.ids(),request.state(),request.note()));}
    @GetMapping("/preferences") public VideoEventOperations.Preferences preferences(){return events.preferences();}
    @PutMapping("/preferences") public VideoEventOperations.Preferences preferences(@RequestBody VideoEventOperations.Preferences preferences){return events.preferences(preferences);}
}
