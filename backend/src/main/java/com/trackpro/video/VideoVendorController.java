package com.trackpro.video;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/video")
public class VideoVendorController {
    private final VideoVendorService vendors;private final VideoVendorSync sync;
    public VideoVendorController(VideoVendorService vendors,VideoVendorSync sync){this.vendors=vendors;this.sync=sync;}
    @GetMapping("/vendor-connections") public List<VideoVendorService.Connection> list(@RequestParam UUID organisationId){return vendors.list(organisationId);}
    @PostMapping("/vendor-connections") @ResponseStatus(HttpStatus.CREATED) public VideoVendorService.Connection create(@RequestBody VideoVendorService.Config config){return vendors.save(null,config);}
    @PutMapping("/vendor-connections/{id}") public VideoVendorService.Connection save(@PathVariable UUID id,@RequestBody VideoVendorService.Config config){return vendors.save(id,config);}
    @GetMapping("/vendor-connections/{id}") public VideoVendorService.Connection status(@PathVariable UUID id){return vendors.status(id);}
    @GetMapping("/vendor-connections/{id}/devices") public List<Map<String,Object>> devices(@PathVariable UUID id){return vendors.bindings(id);}
    @PutMapping("/vendor-connections/{id}/devices") public void bind(@PathVariable UUID id,@RequestBody VideoVendorService.Binding binding){vendors.bind(id,binding);}
    @GetMapping("/vendor-connections/{id}/events") public List<Map<String,Object>> events(@PathVariable UUID id){return vendors.recent(id);}
    public record Window(Instant from,Instant to){}
    @PostMapping("/vendor-connections/{id}/sync") @ResponseStatus(HttpStatus.ACCEPTED) public Map<String,String> sync(@PathVariable UUID id,@RequestBody(required=false) Window request){sync.request(id,request==null?null:request.from(),request==null?null:request.to());return Map.of("status","QUEUED");}
    @PostMapping("/vendor-webhooks/{id}") @ResponseStatus(HttpStatus.ACCEPTED) public VideoVendorService.Ingested webhook(@PathVariable UUID id,@RequestHeader(name="X-SmartTracker-Timestamp",required=false) String timestamp,@RequestHeader(name="X-SmartTracker-Signature",required=false) String signature,HttpServletRequest request)throws IOException{if(timestamp==null||!timestamp.matches("[0-9]{10,12}")||signature==null||!signature.matches("(?i)[0-9a-f]{64}"))throw new com.trackpro.exception.BadRequestException("A signed vendor timestamp and signature are required");if(request.getContentLengthLong()>1024*1024)throw new com.trackpro.exception.BadRequestException("Vendor webhook exceeds 1 MiB");byte[] bytes=request.getInputStream().readNBytes(1024*1024+1);return vendors.webhook(id,timestamp,signature,bytes);}
}
