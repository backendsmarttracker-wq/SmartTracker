package com.trackpro.video;
import java.time.Instant;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController @RequestMapping("/api/v1/video/workflows")
public class VideoEvidenceWorkflowController {
    private final VideoEvidenceWorkflows notes;private final VideoEvidenceShares shares;private final VideoCasePacks packs;private final VideoCoachingService coaching;
    public VideoEvidenceWorkflowController(VideoEvidenceWorkflows notes,VideoEvidenceShares shares,VideoCasePacks packs,VideoCoachingService coaching){this.notes=notes;this.shares=shares;this.packs=packs;this.coaching=coaching;}
    @GetMapping("/cameras/{device}/events/{event}/annotations") public Object notes(@PathVariable UUID device,@PathVariable UUID event,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return notes.notes(device,event,limit,offset);}
    @PostMapping("/cameras/{device}/events/{event}/annotations") public Object annotate(@PathVariable UUID device,@PathVariable UUID event,@RequestBody VideoEvidenceWorkflows.AnnotationRequest request){return notes.annotate(device,event,request);}
    @GetMapping("/media/{media}/shares") public Object shares(@PathVariable UUID media){return shares.list(media);}
    @PostMapping("/media/{media}/shares") public Object share(@PathVariable UUID media,@RequestBody VideoEvidenceShares.Create request){return shares.create(media,request);}
    @PostMapping("/shares/{id}/revoke") public ResponseEntity<Void> revoke(@PathVariable UUID id){shares.revoke(id);return ResponseEntity.noContent().build();}
    @PostMapping("/cameras/{device}/events/{event}/casepacks") public Object pack(@PathVariable UUID device,@PathVariable UUID event){return packs.prepare(device,event);}
    @GetMapping("/casepacks/{id}/download") public ResponseEntity<StreamingResponseBody> download(@PathVariable UUID id){var file=packs.download(id);return ResponseEntity.ok().header("Cache-Control","private, no-store").header("X-Content-Type-Options","nosniff").header("Content-Disposition","attachment; filename=\"evidence-"+id+".zip\"").contentType(MediaType.parseMediaType("application/zip")).contentLength(file.size()).body(output->packs.write(file,output));}
    @GetMapping("/cameras/{device}/coaching/subjects") public Object subjects(@PathVariable UUID device,@RequestParam Instant from,@RequestParam Instant to){return coaching.subjects(device,from,to);}
    @GetMapping("/cameras/{device}/coaching") public Object coaching(@PathVariable UUID device,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return coaching.list(device,limit,offset);}
    @PostMapping("/cameras/{device}/coaching") public Object assign(@PathVariable UUID device,@RequestBody VideoCoachingService.Create request){return coaching.create(device,request);}
    record Completion(String note){}
    @PostMapping("/cameras/{device}/coaching/{id}/complete") public ResponseEntity<Void> complete(@PathVariable UUID device,@PathVariable UUID id,@RequestBody Completion request){coaching.complete(device,id,request.note());return ResponseEntity.noContent().build();}
}
