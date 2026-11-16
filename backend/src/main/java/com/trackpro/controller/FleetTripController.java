package com.trackpro.controller;

import com.trackpro.exception.BadRequestException;
import com.trackpro.reporting.ReportFileWriter;
import com.trackpro.service.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/trips/fleet")
public class FleetTripController {
    private final FleetTripService service;
    public FleetTripController(FleetTripService service){this.service=service;}
    @GetMapping({"","/export"}) public Object trips(jakarta.servlet.http.HttpServletRequest request,
            @RequestParam Instant from,@RequestParam Instant to,@RequestParam(required=false) List<UUID> organisationId,
            @RequestParam(required=false) UUID deviceId,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="") String status,@RequestParam(defaultValue="0") double minDistanceKm,
            @RequestParam(defaultValue="0") int minDurationMinutes,@RequestParam(defaultValue="trips") String group,
            @RequestParam(defaultValue="Africa/Lagos") String timeZone,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="25") int size,@RequestParam(defaultValue="startedAt,desc") String sort,
            @RequestParam(defaultValue="csv") String format,@RequestParam(required=false) UUID tripId) throws java.io.IOException {
        var rows=service.rows(new FleetTripService.Filter(from,to,organisationId,deviceId,search,status,minDistanceKm,minDurationMinutes,group,timeZone));
        if(tripId!=null){if(!group.equals("trips"))throw new BadRequestException("Select individual trips before exporting a trip");rows=rows.stream().filter(row->row.id().equals(tripId.toString())).toList();}
        if(!request.getRequestURI().endsWith("/export"))return service.page(rows,page,size,sort);
        if(!List.of("csv","xlsx").contains(format))throw new BadRequestException("Choose CSV or Excel");
        var definition=new FuelReportService.Definition("fleet-trips","Fleet trips","Recorded trips starting in the selected period; metrics stop at the period end.",List.of(
                c("vehiclePlate","Vehicle",false),c("deviceName","Device",false),c("driverName","Driver",false),c("day","Day",false),c("startedAt","Started",false),c("endedAt","Ended",false),c("status","Status",false),c("tripCount","Trips",true),c("distanceKm","Recorded distance (km)",true),c("durationSeconds","Duration (seconds)",true)));
        var values=service.sorted(rows,sort).stream().map(row->{Map<String,Object> data=new LinkedHashMap<>();data.put("vehiclePlate",row.vehiclePlate());data.put("deviceName",row.deviceName());data.put("driverName",row.driverName());data.put("day",row.day());data.put("startedAt",row.startedAt());data.put("endedAt",row.endedAt());data.put("status",row.status());data.put("tripCount",row.tripCount());data.put("distanceKm",row.distanceKm());data.put("durationSeconds",row.durationSeconds());return data;}).toList();
        byte[] content=format.equals("xlsx")?ReportFileWriter.xlsx(definition,values):ReportFileWriter.csv(definition,values).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return ResponseEntity.ok().header("content-type",format.equals("xlsx")?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"text/csv; charset=utf-8").header("content-disposition","attachment; filename=\"fleet-trips."+format+"\"").header("cache-control","private, no-store").body(content);
    }
    private static FuelReportService.Column c(String key,String label,boolean numeric){return new FuelReportService.Column(key,label,numeric);}
}
