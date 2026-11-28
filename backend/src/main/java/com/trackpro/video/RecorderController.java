package com.trackpro.video;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/video/recorders/{device}")
public class RecorderController {
    private final RecorderIdentityService identities;private final RecorderCommandService commands;
    @org.springframework.beans.factory.annotation.Autowired private RecorderRecordingService recordings;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private com.fasterxml.jackson.databind.ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired private RecorderMediaMetrics metrics;
    @org.springframework.beans.factory.annotation.Autowired private RecordingResourceStore resources;
    @org.springframework.beans.factory.annotation.Autowired private VideoRecorderSettings settings;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<RecorderControlServer> controls;
    public RecorderController(RecorderIdentityService identities,RecorderCommandService commands){this.identities=identities;this.commands=commands;}
    @PostMapping("/enrolment") public RecorderIdentityService.Enrolment enrol(@PathVariable UUID device){return identities.enrol(device);}
    @GetMapping("/settings") public VideoRecorderSettings.Settings settings(@PathVariable UUID device){return settings.get(device);}
    @PutMapping("/settings") public VideoRecorderSettings.Settings settings(@PathVariable UUID device,@RequestBody VideoRecorderSettings.Settings request){return settings.save(device,request);}
    @PostMapping("/alarm-settings") public RecorderCommandService.Result alarmSettings(@PathVariable UUID device,@RequestBody VideoRecorderSettings.AlarmPatch request){return settings.alarm(device,request);}
    public record Command(UUID requestId,String command,JsonNode arguments){}
    public record Status(UUID deviceId,boolean connected,Integer maxVideoChannels,JsonNode capabilities,java.time.Instant lastSeenAt,List<RecorderMediaMetrics.Snapshot> media){}
    @GetMapping("/status") public Status status(@PathVariable UUID device){
        identities.require(device,com.trackpro.security.PlatformCapability.DEVICE_READ);var row=jdbc.queryForMap("SELECT max_video_channels,capabilities,last_seen_at FROM video_recorders WHERE device_id=?",device);JsonNode capabilities;
        try{capabilities=row.get("capabilities")==null?json.createObjectNode():json.readTree((String)row.get("capabilities"));}catch(java.io.IOException invalid){capabilities=json.createObjectNode();}
        var server=controls.getIfAvailable();return new Status(device,server!=null&&server.connected(device),(Integer)row.get("max_video_channels"),capabilities,row.get("last_seen_at")==null?null:com.trackpro.service.SqlInstant.read(row.get("last_seen_at")),metrics.snapshot(device));
    }
    @PostMapping("/commands") public RecorderCommandService.Result send(@PathVariable UUID device,@RequestBody Command request){return commands.send(device,request.command(),request.arguments(),request.requestId());}
    @GetMapping("/commands") public List<RecorderCommandService.Result> history(@PathVariable UUID device,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return commands.history(device,limit,offset);}
    @GetMapping("/recordings/{request}") public RecordingResourceStore.Page recordings(@PathVariable UUID device,@PathVariable UUID request,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return resources.page(device,request,limit,offset);}
    public record RecordingRequest(UUID requestId,UUID resourceId){}
    @PostMapping("/recording-upload") public RecorderCommandService.Result recording(@PathVariable UUID device,@RequestBody RecordingRequest request){if(request.resourceId()==null)throw new com.trackpro.exception.BadRequestException("Choose a recording from a completed resource list");return recordings.resource(device,request.requestId(),request.resourceId());}
    public record RecordingControl(UUID operationId,Integer action){}
    @PostMapping("/recording-upload/{request}/control") public RecorderRecordingService.ControlResult recordingControl(@PathVariable UUID device,@PathVariable UUID request,@RequestBody RecordingControl control){if(control.action()==null)throw new com.trackpro.exception.BadRequestException("Choose pause, resume or cancel");return recordings.control(device,request,control.operationId(),control.action());}
}
