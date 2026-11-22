package com.trackpro.reporting;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Report recipient contacts and recipient search, under both scheduling workspaces (reports and maintenance). */
@RestController
@RequestMapping({"/api/v1/report-schedules","/api/v1/maintenance/report-schedules"})
public class ReportContactController {
    public record ImportRequest(UUID organisationId,List<Map<String,String>> rows) {}
    private final ReportContactService service;
    public ReportContactController(ReportContactService service){this.service=service;}
    private String area(HttpServletRequest request){return request.getRequestURI().startsWith("/api/v1/maintenance/")?"maintenance":"reports";}
    @GetMapping("/contacts") public Page<ReportContactService.Row> list(HttpServletRequest request,@RequestParam(required=false) List<UUID> organisationId,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,@RequestParam(defaultValue="name,asc") String sort){return service.list(area(request),organisationId,search,page,size,sort);}
    @GetMapping("/contacts/{id}") public ReportContactService.Row get(HttpServletRequest request,@PathVariable UUID id){return service.get(area(request),id);}
    @PostMapping("/contacts") @ResponseStatus(HttpStatus.CREATED) public ReportContactService.Row create(HttpServletRequest request,@RequestBody ReportContactService.Request body){return service.create(area(request),body);}
    @PutMapping("/contacts/{id}") public ReportContactService.Row update(HttpServletRequest request,@PathVariable UUID id,@RequestBody ReportContactService.Request body){return service.update(area(request),id,body);}
    @DeleteMapping("/contacts/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(HttpServletRequest request,@PathVariable UUID id){service.delete(area(request),id);}
    @PostMapping("/contacts/import") public ReportContactService.ImportResult importRows(HttpServletRequest request,@RequestBody ImportRequest body){return service.importRows(area(request),body.organisationId(),body.rows());}
    @GetMapping("/recipients") public List<ReportContactService.Suggestion> recipients(HttpServletRequest request,@RequestParam(required=false) List<UUID> organisationId,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="10") int limit,@RequestParam(required=false) List<String> email){return email==null||email.isEmpty()?service.suggestions(area(request),organisationId,search,limit):service.resolve(area(request),organisationId,email);}
}
