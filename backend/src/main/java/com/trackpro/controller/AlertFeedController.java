package com.trackpro.controller;

import com.trackpro.security.*;
import com.trackpro.exception.*;
import com.trackpro.alert.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController @RequestMapping("/api/v1/telemetry/alerts")
public class AlertFeedController {
    private final NamedParameterJdbcTemplate jdbc; private final DeviceScope scopes;
    public AlertFeedController(NamedParameterJdbcTemplate jdbc, DeviceScope scopes) { this.jdbc=jdbc; this.scopes=scopes; }
    public record Filters(Instant from, Instant to, String type, String severity, UUID deviceId, Boolean acknowledged, String search, List<UUID> organisationId) {}
    record Query(String where, MapSqlParameterSource params) {}
    private Query query(Filters filters) {
        var p=scopes.resolve(filters.organisationId()).parameters();
        String where=" FROM device_alerts a JOIN devices d ON d.id=a.device_id WHERE "+DeviceScope.fleetPredicate()+" AND (d.data_visible_from IS NULL OR a.alert_time>=d.data_visible_from)";
        if(filters.from()!=null&&filters.to()!=null&&filters.from().isAfter(filters.to()))throw new BadRequestException("From must be before to.");
        if(filters.from()!=null){where+=" AND a.alert_time>=:from";p.addValue("from",Timestamp.from(filters.from()));}
        if(filters.to()!=null){where+=" AND a.alert_time<=:to";p.addValue("to",Timestamp.from(filters.to()));}
        if(filters.type()!=null&&!filters.type().isBlank()){try{AlertType.valueOf(filters.type());}catch(IllegalArgumentException ex){throw new BadRequestException("Unknown alert type");}where+=" AND a.alert_type=:type";p.addValue("type",filters.type());}
        if(filters.severity()!=null&&!filters.severity().isBlank()){
            // One severity or a comma list ("HIGH,CRITICAL" is the Critical card).
            var severities=java.util.Arrays.stream(filters.severity().split(",")).map(String::trim).filter(v->!v.isEmpty()).distinct().toList();
            try{severities.forEach(AlertSeverity::valueOf);}catch(IllegalArgumentException ex){throw new BadRequestException("Unknown severity");}
            where+=" AND a.severity IN (:severity)";p.addValue("severity",severities);}
        if(filters.deviceId()!=null){where+=" AND a.device_id=:device";p.addValue("device",filters.deviceId());}
        if(filters.acknowledged()!=null){where+=" AND a.acknowledged=:ack";p.addValue("ack",filters.acknowledged());}
        if(filters.search()!=null&&!filters.search().isBlank()){
            if(filters.search().length()>200)throw new BadRequestException("Search at most 200 characters");
            where+=" AND (lower(coalesce(a.message,'')) LIKE :search ESCAPE '!' OR lower(d.name) LIKE :search ESCAPE '!' OR lower(coalesce(d.vehicle_plate,'')) LIKE :search ESCAPE '!')";
            p.addValue("search","%"+filters.search().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");
        }
        return new Query(where,p);
    }
    public record AlertRow(UUID id, UUID deviceId, String vehicle, Instant alertTime, String alertType, String severity, String message, boolean acknowledged) {}
    public record Page(List<AlertRow> content,long totalElements,int number,int size) {}
    private final org.springframework.jdbc.core.RowMapper<AlertRow> row=(r,i)->new AlertRow(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),r.getString("vehicle"),r.getTimestamp("alert_time").toInstant(),r.getString("alert_type"),r.getString("severity"),r.getString("message"),r.getBoolean("acknowledged"));
    private static final String SELECT="SELECT a.id,a.device_id,coalesce(nullif(d.vehicle_plate,''),d.name) AS vehicle,a.alert_time,a.alert_type,a.severity,a.message,a.acknowledged";
    @GetMapping("/page")
    public Page page(@ModelAttribute Filters filters,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="25")int size,@RequestParam(defaultValue="alertTime,desc")String sort) {
        if(page<0||page>1000000||size<1||size>100)throw new BadRequestException("Choose a valid page and 1–100 rows");
        var q=query(filters); String[] order=sort.split(","); String column=switch(order[0]){case "vehicle"->"d.name";case "alertType"->"a.alert_type";case "severity"->"a.severity";case "acknowledged"->"a.acknowledged";case "alertTime"->"a.alert_time";default->throw new BadRequestException("Unknown sort column");};
        String direction=order.length>1&&order[1].equalsIgnoreCase("asc")?" ASC":" DESC";
        long count=jdbc.queryForObject("SELECT count(*)"+q.where(),q.params(),Long.class);
        return new Page(jdbc.query(SELECT+q.where()+" ORDER BY "+column+direction+",a.id DESC LIMIT :limit OFFSET :offset",q.params().addValue("limit",size).addValue("offset",(long)page*size),row),count,page,size);
    }
    public record Summary(long total,long today,long unacknowledged,long critical,Map<String,Long> types) {}
    @GetMapping("/summary")
    public Summary summary(@ModelAttribute Filters filters,@RequestParam(required=false) String timeZone) {
        // "Today" is the viewer's calendar day (their browser time zone); UTC when none or an unknown zone is sent.
        java.time.ZoneId zone=ZoneOffset.UTC;
        if(timeZone!=null&&!timeZone.isBlank()&&timeZone.length()<=64){try{zone=java.time.ZoneId.of(timeZone.trim());}catch(java.time.DateTimeException ignored){zone=ZoneOffset.UTC;}}
        var q=query(filters);q.params().addValue("today",Timestamp.from(LocalDate.now(zone).atStartOfDay(zone).toInstant()));
        var counts=jdbc.queryForMap("SELECT count(*) AS total,coalesce(sum(CASE WHEN a.alert_time>=:today THEN 1 ELSE 0 END),0) AS today,coalesce(sum(CASE WHEN a.acknowledged=false THEN 1 ELSE 0 END),0) AS unacknowledged,coalesce(sum(CASE WHEN a.severity IN ('HIGH','CRITICAL') THEN 1 ELSE 0 END),0) AS critical"+q.where(),q.params());
        var types=new LinkedHashMap<String,Long>();jdbc.query("SELECT a.alert_type,count(*) AS count"+q.where()+" GROUP BY a.alert_type ORDER BY count(*) DESC,a.alert_type LIMIT 3",q.params(),(org.springframework.jdbc.core.RowCallbackHandler)rs->types.put(rs.getString("alert_type"),rs.getLong("count")));
        return new Summary(((Number)counts.get("total")).longValue(),((Number)counts.get("today")).longValue(),((Number)counts.get("unacknowledged")).longValue(),((Number)counts.get("critical")).longValue(),types);
    }
    public record Bulk(@NotEmpty @Size(max=500) List<@NotNull UUID> ids,List<UUID> organisationId) {}
    @PostMapping("/acknowledge-bulk") @Transactional
    public Map<String,Integer> acknowledge(@Valid @RequestBody Bulk request) {
        var q=query(new Filters(null,null,null,null,null,null,null,request.organisationId()));q.params().addValue("ids",new LinkedHashSet<>(request.ids()));
        var ids=jdbc.queryForList("SELECT a.id"+q.where()+" AND a.id IN (:ids)",q.params(),UUID.class);
        if(ids.size()!=new HashSet<>(request.ids()).size())throw new NotFoundException("One or more alerts are unavailable");
        q.params().addValue("actorId",CurrentUser.userId()).addValue("now",Timestamp.from(Instant.now()));
        int updated=jdbc.update("UPDATE device_alerts SET acknowledged=true,ack_by=:actorId,ack_at=:now WHERE id IN (:ids) AND acknowledged=false",q.params());
        return Map.of("acknowledged",updated);
    }
    /** Marks every unread alert the caller can see (optionally narrowed by the same filters as the list) in one statement. */
    public record AcknowledgeAll(Instant from,Instant to,String type,String severity,UUID deviceId,String search,List<UUID> organisationId) {}
    @PostMapping("/acknowledge-all") @Transactional
    public Map<String,Integer> acknowledgeAll(@RequestBody(required=false) AcknowledgeAll request) {
        var r=request==null?new AcknowledgeAll(null,null,null,null,null,null,null):request;
        var q=query(new Filters(r.from(),r.to(),r.type(),r.severity(),r.deviceId(),false,r.search(),r.organisationId()));
        q.params().addValue("actorId",CurrentUser.userId()).addValue("now",Timestamp.from(Instant.now()));
        int updated=jdbc.update("UPDATE device_alerts SET acknowledged=true,ack_by=:actorId,ack_at=:now WHERE acknowledged=false AND id IN (SELECT a.id"+q.where()+")",q.params());
        return Map.of("acknowledged",updated);
    }
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(@ModelAttribute Filters filters) {
        var q=query(filters);
        StreamingResponseBody stream=output->{
            var writer=new java.io.OutputStreamWriter(output,java.nio.charset.StandardCharsets.UTF_8);writer.write("vehicle,alertTime,alertType,severity,message,acknowledged\r\n");
            try(var rows=jdbc.queryForStream(SELECT+q.where()+" ORDER BY a.alert_time DESC,a.id DESC",q.params(),row)){
                var iterator=rows.iterator();while(iterator.hasNext()){var item=iterator.next();writer.write(String.join(",",csv(item.vehicle()),csv(item.alertTime().toString()),csv(item.alertType()),csv(item.severity()),csv(item.message()),Boolean.toString(item.acknowledged()))+"\r\n");}
            }writer.flush();
        };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header("Content-Disposition","attachment; filename=alerts.csv").cacheControl(CacheControl.noStore()).body(stream);
    }
    private static String csv(String value){String s=value==null?"":value;if(s.stripLeading().matches("^[=+@-].*"))s="'"+s;return "\""+s.replace("\"","\"\"")+"\"";}
}
