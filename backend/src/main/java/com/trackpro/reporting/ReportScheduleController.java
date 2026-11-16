package com.trackpro.reporting;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/report-schedules","/api/v1/maintenance/report-schedules"})
public class ReportScheduleController {
    private final ReportScheduleService service;private final ReportDeliveryWorker worker;
    public ReportScheduleController(ReportScheduleService service,ReportDeliveryWorker worker){this.service=service;this.worker=worker;}
    private String area(HttpServletRequest request){return request.getRequestURI().startsWith("/api/v1/maintenance/")?"maintenance":"reports";}
    @GetMapping("/metadata") public Map<String,Object> metadata(HttpServletRequest request){return service.metadata(area(request));}
    @GetMapping public Page<ReportScheduleService.Row> list(HttpServletRequest request,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String status,@RequestParam(defaultValue="createdAt,desc") String sort){return service.list(area(request),page,size,search,status,sort);}
    @PostMapping public ReportScheduleService.Row create(HttpServletRequest request,@RequestBody ReportScheduleService.Request body){return service.save(area(request),null,body);}
    @PutMapping("/{id}") public ReportScheduleService.Row update(HttpServletRequest request,@PathVariable UUID id,@RequestBody ReportScheduleService.Request body){return service.save(area(request),id,body);}
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(HttpServletRequest request,@PathVariable UUID id){service.delete(area(request),id);return ResponseEntity.noContent().build();}
    @PostMapping("/{id}/run") public ReportScheduleService.RunRow run(HttpServletRequest request,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key){var run=service.queueManual(area(request),id,key);if(run.status().equals("QUEUED"))worker.process(run.id());return run;}
    @GetMapping("/{id}/runs") public Page<ReportScheduleService.RunRow> history(HttpServletRequest request,@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.history(area(request),id,page,size);}
    @GetMapping("/{id}/runs/{runId}/download") public ResponseEntity<byte[]> download(HttpServletRequest request,@PathVariable UUID id,@PathVariable UUID runId){var artifact=service.download(area(request),id,runId);return ResponseEntity.ok().header("content-type",artifact.contentType()).header("content-disposition","attachment; filename=\""+artifact.fileName()+"\"").header("cache-control","private, no-store").body(artifact.content());}
}
