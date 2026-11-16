package com.trackpro.service;
import com.trackpro.exception.BadRequestException;
import com.trackpro.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registry and work-order totals are database aggregates; bounded previews never stand in for totals. */
@Service @Transactional(readOnly=true)
public class HubOverviewService {
    public record Metric(String label,long value){}
    public record Item(UUID id,String title,String status,String href){}
    public record Overview(List<Metric> metrics,String recentTitle,List<Item> recent,String attentionTitle,List<Item> attention,LocalDate date){}
    private final NamedParameterJdbcTemplate jdbc;private final DeviceScope devices;private final AccountScopeResolver accounts;private final com.trackpro.repository.OrganisationRepository organisations;
    public HubOverviewService(NamedParameterJdbcTemplate jdbc,DeviceScope devices,AccountScopeResolver accounts,com.trackpro.repository.OrganisationRepository organisations){this.jdbc=jdbc;this.devices=devices;this.accounts=accounts;this.organisations=organisations;}
    public Overview get(String module,List<UUID> selected){
        if(!Set.of("control","video","maintenance").contains(module))throw new BadRequestException("Unknown overview workspace");
        if(module.equals("maintenance"))return maintenance(selected);
        var scope=devices.resolve(selected);var parameters=scope.parameters();String where=DeviceScope.predicate()+(module.equals("video")?" AND lower(d.device_type)='dashcam'":"");
        var totals=jdbc.queryForMap("SELECT count(*) AS total,coalesce(sum(CASE WHEN nullif(trim(d.vehicle_plate),'') IS NULL THEN 1 ELSE 0 END),0) AS missing_labels,coalesce(sum(CASE WHEN d.gateway_device_id IS NOT NULL THEN 1 ELSE 0 END),0) AS linked,coalesce(sum(CASE WHEN lower(coalesce(d.device_type,'')) NOT IN ('fuel sensor','dashcam') AND coalesce(d.activation_status,'UNACTIVATED')<>'ACTIVE' THEN 1 ELSE 0 END),0) AS awaiting FROM devices d WHERE "+where,parameters);
        boolean video=module.equals("video");String target=video?"/app/video/cameras":"/app/devices-mgmt";
        var metrics=video?List.of(new Metric("Registered cameras",number(totals,"total")),new Metric("Vehicle linked",number(totals,"linked")),new Metric("Standalone cameras",number(totals,"total")-number(totals,"linked"))):List.of(new Metric("Registered devices",number(totals,"total")),new Metric("Vehicle labels missing",number(totals,"missing_labels")),new Metric("Awaiting activation",number(totals,"awaiting")));
        String projection="SELECT d.id,coalesce(nullif(d.vehicle_plate,''),nullif(d.name,''),d.imei) AS title,coalesce(d.activation_status,'UNACTIVATED') AS state FROM devices d WHERE ";
        var recent=jdbc.query(projection+where+" ORDER BY d.created_at DESC,d.id DESC LIMIT 6",parameters,(row,index)->new Item(row.getObject("id",UUID.class),row.getString("title"),video?"Camera registered":row.getString("state"),video?target+"?search="+java.net.URLEncoder.encode(row.getString("title"),java.nio.charset.StandardCharsets.UTF_8):"/app/devices?vehicle="+row.getObject("id",UUID.class)));
        var attention=jdbc.query(projection+where+" AND (nullif(trim(d.name),'') IS NULL OR d.name=d.imei"+(video?"":" OR (lower(coalesce(d.device_type,'')) NOT IN ('fuel sensor','dashcam') AND coalesce(d.activation_status,'UNACTIVATED')<>'ACTIVE')")+") ORDER BY d.created_at DESC,d.id DESC LIMIT 6",parameters,(row,index)->new Item(row.getObject("id",UUID.class),row.getString("title"),video?"Add a camera label":"Review activation and labels",target+"?search="+java.net.URLEncoder.encode(row.getString("title"),java.nio.charset.StandardCharsets.UTF_8)));
        return new Overview(metrics,video?"Recent cameras":"Recent devices",recent,"Setup checks",attention,LocalDate.now(ZoneOffset.UTC));
    }
    private Overview maintenance(List<UUID> selected){
        var scope=accounts.resolve(PlatformCapability.ACCOUNT_READ);var ids=scope.accountIds();boolean global=scope.global();
        if(selected!=null){if(selected.size()>1000||selected.stream().anyMatch(id->id==null||!scope.permits(id)||!organisations.existsById(id)))throw new org.springframework.security.access.AccessDeniedException("Selected account is unavailable");ids=new LinkedHashSet<>(selected);global=false;}
        var parameters=new MapSqlParameterSource("globalScope",global).addValue("ids",ids.isEmpty()?Set.of(new UUID(0,0)):ids).addValue("actor",scope.userId()).addValue("personal",scope.personalAssignments()).addValue("today",java.sql.Date.valueOf(LocalDate.now(ZoneOffset.UTC)));
        String where="(:globalScope=true OR m.organisation_id IN (:ids) OR (:personal=true AND m.organisation_id IS NULL AND m.created_by=:actor))";
        String open="upper(m.status) NOT IN ('COMPLETED','DONE','CANCELLED')";
        var totals=jdbc.queryForMap("SELECT count(*) AS total,coalesce(sum(CASE WHEN "+open+" THEN 1 ELSE 0 END),0) AS open_count,coalesce(sum(CASE WHEN "+open+" AND m.due_date<:today THEN 1 ELSE 0 END),0) AS overdue FROM maintenance_records m WHERE "+where,parameters);
        var recent=jdbc.query("SELECT m.id,m.task,m.status FROM maintenance_records m WHERE "+where+" ORDER BY m.created_at DESC,m.id DESC LIMIT 6",parameters,(row,index)->new Item(row.getObject("id",UUID.class),row.getString("task"),row.getString("status"),"/app/maintenance?search="+java.net.URLEncoder.encode(row.getString("task"),java.nio.charset.StandardCharsets.UTF_8)));
        var attention=jdbc.query("SELECT m.id,m.task,m.status FROM maintenance_records m WHERE "+where+" AND "+open+" AND m.due_date<:today ORDER BY m.due_date,m.id LIMIT 6",parameters,(row,index)->new Item(row.getObject("id",UUID.class),row.getString("task"),"Overdue","/app/maintenance?search="+java.net.URLEncoder.encode(row.getString("task"),java.nio.charset.StandardCharsets.UTF_8)));
        return new Overview(List.of(new Metric("Service records",number(totals,"total")),new Metric("Open work orders",number(totals,"open_count")),new Metric("Overdue",number(totals,"overdue"))),"Recent work orders",recent,"Overdue work",attention,LocalDate.now(ZoneOffset.UTC));
    }
    private static long number(Map<String,Object> row,String field){return ((Number)row.get(field)).longValue();}
}
