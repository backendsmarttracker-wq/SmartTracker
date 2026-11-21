package com.trackpro.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class FleetReportCatalog {
    public static final List<String> KINDS=java.util.stream.Stream.concat(List.of("fuel-consumption","fuel-drivers","fuel-forecast","fuel-refuels","fuel-drains","fuel-trips","video-events","video-analytics","maintenance-history","maintenance-due","sms-delivery").stream(),TrackingReportService.KINDS.stream()).toList();
    private final FuelReportService fuel;
    private final OperationalReportService operational;
    private final TrackingReportService tracking;
    public FleetReportCatalog(FuelReportService fuel,OperationalReportService operational,TrackingReportService tracking){this.fuel=fuel;this.operational=operational;this.tracking=tracking;}
    public FuelReportService.Definition definition(String kind){return TrackingReportService.KINDS.contains(kind)?TrackingReportService.definition(kind):kind.startsWith("fuel-")?FuelReportService.definition(kind):OperationalReportService.definition(kind);}
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> organisations){return rows(kind,from,to,organisations,java.time.ZoneOffset.UTC);}
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> organisations,java.time.ZoneId zone){definition(kind);return TrackingReportService.KINDS.contains(kind)?tracking.rows(kind,from,to,organisations,zone):kind.startsWith("fuel-")?fuel.rows(kind,from,to,organisations):operational.rows(kind,from,to,organisations);}
}
