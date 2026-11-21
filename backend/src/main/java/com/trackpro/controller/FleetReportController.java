package com.trackpro.controller;

import com.trackpro.exception.BadRequestException;
import com.trackpro.service.FuelReportService;
import com.trackpro.service.OperationalReportService;
import com.trackpro.security.CurrentUser;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports")
public class FleetReportController {
    private final FuelReportService fuel;
    private final OperationalReportService operational;
    private final com.trackpro.service.DeviceDirectoryService directory;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.service.TrackingReportService tracking;
    public FleetReportController(FuelReportService fuel,OperationalReportService operational,com.trackpro.service.DeviceDirectoryService directory){this.fuel=fuel;this.operational=operational;this.directory=directory;}
    private FuelReportService.Definition schema(String kind){return com.trackpro.service.TrackingReportService.KINDS.contains(kind)?com.trackpro.service.TrackingReportService.definition(kind):kind.startsWith("fuel-")?FuelReportService.definition(kind):OperationalReportService.definition(kind);}
    @GetMapping("/{kind}/schema")
    public FuelReportService.Definition definition(@PathVariable String kind){CurrentUser.principal();return schema(kind);}
    private List<Map<String,Object>> data(String kind,Instant from,Instant to,List<UUID> orgIds){return data(kind,from,to,orgIds,null);}
    /** The viewer's time zone (browser) groups daily rows; unknown or missing zones fall back to UTC. */
    static java.time.ZoneId zone(String timeZone){
        if(timeZone==null||timeZone.isBlank()||timeZone.length()>64)return java.time.ZoneOffset.UTC;
        try{return java.time.ZoneId.of(timeZone.trim());}catch(java.time.DateTimeException invalid){return java.time.ZoneOffset.UTC;}
    }
    private List<Map<String,Object>> data(String kind,Instant from,Instant to,List<UUID> orgIds,String timeZone){
        FuelReportService.validatePeriod(from,to);CurrentUser.principal();
        directory.validateSelection(orgIds);
        // Regenerate derived results rather than caching them across authority or ownership changes.
        return com.trackpro.service.TrackingReportService.KINDS.contains(kind)?tracking.rows(kind,from,to,orgIds,zone(timeZone)):kind.startsWith("fuel-")?fuel.rows(kind,from,to,orgIds):operational.rows(kind,from,to,orgIds);
    }
    @GetMapping("/{kind}")
    public Map<String,Object> result(@PathVariable String kind,@RequestParam Instant from,@RequestParam Instant to,
            @RequestParam(required=false) List<UUID> organisationId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String sort,@RequestParam(defaultValue="") String status,
            @RequestParam(required=false) String timeZone){
        var definition=schema(kind);var source=data(kind,from,to,organisationId,timeZone);var rows=filtered(definition,source,search,sort,status);
        int safeSize=Math.max(1,Math.min(100,size)),safePage=Math.max(0,page),start=(int)Math.min(rows.size(),(long)safePage*safeSize),end=Math.min(rows.size(),start+safeSize);
        var result=new LinkedHashMap<String,Object>();result.put("content",rows.subList(start,end));result.put("totalElements",rows.size());result.put("totalPages",Math.max(1,(int)Math.ceil(rows.size()/(double)safeSize)));result.put("number",safePage);result.put("size",safeSize);var summary=summary(rows,definition);
        // Status choices come from the rows before the status filter, so another status can be picked directly.
        if(!status.isBlank())summary.put("statuses",summary(filtered(definition,source,search,sort,""),definition).get("statuses"));
        result.put("summary",summary);return result;
    }
    private List<Map<String,Object>> filtered(FuelReportService.Definition definition,List<Map<String,Object>> source,String search,String sort,String status){
        if(search.length()>256)throw new BadRequestException("Search must contain at most 256 characters");
        String needle=search.trim().toLowerCase(java.util.Locale.ROOT);var rows=new ArrayList<>(source.stream().filter(row->needle.isEmpty()||row.values().toString().toLowerCase(java.util.Locale.ROOT).contains(needle)).filter(row->status.isBlank()||status.equalsIgnoreCase(String.valueOf(row.get("status")))).toList());
        if(!sort.isBlank()){String[] parts=sort.split(",");String key=parts[0];if(definition.columns().stream().noneMatch(column->column.key().equals(key)))throw new BadRequestException("Unknown sort column");rows.sort((a,b)->{Object x=a.get(key),y=b.get(key);int compared=x==null?(y==null?0:-1):y==null?1:x instanceof Number nx&&y instanceof Number ny?Double.compare(nx.doubleValue(),ny.doubleValue()):x.toString().compareToIgnoreCase(y.toString());return parts.length>1&&parts[1].equalsIgnoreCase("desc")?-compared:compared;});}
        return rows;
    }
    private Map<String,Object> summary(List<Map<String,Object>> rows,FuelReportService.Definition definition){
        var totals=new LinkedHashMap<String,Object>();for(var column:definition.columns())if(column.numeric()){var numbers=rows.stream().map(row->row.get(column.key())).filter(value->value instanceof Number).map(value->(Number)value).toList();totals.put(column.key(),numbers.isEmpty()?null:numbers.stream().mapToDouble(Number::doubleValue).sum());}
        var result=new LinkedHashMap<String,Object>();result.put("rows",rows.size());result.put("vehicles",rows.stream().map(row->row.get("deviceId")).filter(java.util.Objects::nonNull).distinct().count());result.put("totals",totals);
        var states=new LinkedHashMap<String,Long>();rows.forEach(row->{if(row.get("status")!=null)states.merge(String.valueOf(row.get("status")),1L,Long::sum);});result.put("statuses",states);return result;
    }
    @GetMapping("/{kind}/export")
    public ResponseEntity<byte[]> export(@PathVariable String kind,@RequestParam Instant from,@RequestParam Instant to,
            @RequestParam(required=false) List<UUID> organisationId,@RequestParam(defaultValue="csv") String format,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String sort,@RequestParam(defaultValue="") String status,
            @RequestParam(required=false) String timeZone) throws java.io.IOException {
        var definition=schema(kind);var rows=filtered(definition,data(kind,from,to,organisationId,timeZone),search,sort,status);
        if(!List.of("csv","xlsx").contains(format))throw new BadRequestException("Choose CSV or XLSX");
        byte[] body=format.equals("xlsx")?xlsx(definition,rows):csv(definition,rows).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().header("content-type",format.equals("xlsx")?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"text/csv; charset=utf-8").header("content-disposition","attachment; filename=\""+kind+"."+format+"\"").header("cache-control","no-store").body(body);
    }
    static String csv(FuelReportService.Definition definition,List<Map<String,Object>> rows){return com.trackpro.reporting.ReportFileWriter.csv(definition,rows);}
    static byte[] xlsx(FuelReportService.Definition definition,List<Map<String,Object>> rows) throws java.io.IOException {return com.trackpro.reporting.ReportFileWriter.xlsx(definition,rows);}
}
