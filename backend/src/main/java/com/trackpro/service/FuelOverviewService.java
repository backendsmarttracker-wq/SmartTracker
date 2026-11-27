package com.trackpro.service;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.repository.FuelAnalyticsRepository;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/** The Hub uses the same complete vehicle snapshots and reviewed event ledger as the map and reports. */
@Service
public class FuelOverviewService {
    public record Summary(int vehiclesReporting,Double avgFuelPct,Double fuelInTanksL,Double fleetKmPerL,
                          Double consumedL,Double distanceKm,double refuelledL,int refuelCount,int lowFuelVehicles,int sensors){}
    public record Band(String key,String label,int count){}
    public record TankRow(UUID sensorId,String vehicle,Double litres,Double pct,Double capacity){}
    public record EventRow(UUID id,String type,String vehicle,String message,Instant time){}
    public record Overview(Instant from,Instant to,Summary summary,List<Band> bands,int noCapacity,List<TankRow> critical,
                           int criticalTotal,Map<String,Integer> eventsByType,List<EventRow> latestEvents){}
    private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;
    private final FuelAnalyticsRepository analytics;private final VehicleFuelSnapshotService snapshots;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.repository.TelemetryEventRepository telemetry;
    public FuelOverviewService(DeviceDirectoryService directory,DeviceLicenceGate licences,NamedParameterJdbcTemplate jdbc){
        this.directory=directory;this.licences=licences;analytics=new FuelAnalyticsRepository(jdbc);snapshots=new VehicleFuelSnapshotService(jdbc);
    }
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Overview overview(Instant from,Instant to,List<UUID> selected){
        Instant end=to==null?Instant.now():to,start=from==null?end.minus(Duration.ofDays(30)):from;
        FuelReportService.validatePeriod(start,end);
        var registry=new ArrayList<DeviceDto>();
        for(int page=0;;page++){
            var batch=directory.page(PageRequest.of(page,200),"",selected,"fuel-inputs");registry.addAll(batch.getContent());
            if(registry.size()>1000)throw new com.trackpro.exception.BadRequestException("Select a narrower scope: Fuel Hub supports at most 1000 inputs per synchronous request");
            if(!batch.hasNext())break;
        }
        var permitted=new HashSet<UUID>();
        for(int offset=0;offset<registry.size();offset+=200)permitted.addAll(licences.permitted(registry.subList(offset,Math.min(registry.size(),offset+200)).stream().map(DeviceDto::id).toList(),"fuel"));
        var sensors=registry.stream().filter(row->permitted.contains(row.id())).toList();
        var byId=new HashMap<UUID,DeviceDto>();sensors.forEach(row->byId.put(row.id(),row));
        var vehicleNames=new LinkedHashMap<UUID,String>();
        sensors.forEach(sensor->vehicleNames.put(sensor.gatewayDeviceId()==null?sensor.id():sensor.gatewayDeviceId(),sensor.gatewayDeviceName()==null?sensor.name():sensor.gatewayDeviceName()));
        var vehicles=new ArrayList<>(vehicleNames.keySet());var stock=new HashMap<UUID,VehicleFuelSnapshotService.Snapshot>();
        for(int offset=0;offset<vehicles.size();offset+=200){var batch=vehicles.subList(offset,Math.min(vehicles.size(),offset+200));stock.putAll(snapshots.snapshots(batch,Set.copyOf(batch)));}
        var tanks=new ArrayList<TankRow>();stock.forEach((id,snapshot)->tanks.add(new TankRow(id,vehicleNames.get(id),snapshot.fuelLiters(),snapshot.fuelLevelPct(),snapshot.tankCapacityLiters())));
        var totals=analytics.summaries(sensors.stream().map(DeviceDto::id).toList(),start,end);
        boolean measured=!sensors.isEmpty()&&totals.size()==sensors.size()&&totals.stream().allMatch(row->row.usedLiters()!=null);
        Double consumed=measured?totals.stream().mapToDouble(row->row.usedLiters()).sum():null;
        Double distance=null;
        if(telemetry!=null&&!vehicles.isEmpty()){
            var mileage=telemetry.aggregateMileage(vehicles,start,end);
            if(mileage.size()==vehicles.size()&&mileage.stream().allMatch(row->row.getSampleCount()!=null&&row.getSampleCount()>=2&&row.getDistanceM()!=null))distance=mileage.stream().mapToDouble(row->row.getDistanceM()).sum()/1000;
        }
        var events=analytics.events(sensors.stream().map(DeviceDto::id).toList(),start,end).stream().filter(row->"CONFIRMED".equals(row.status())).toList();
        int fills=(int)events.stream().filter(row->row.changeLiters()>0).count();double filled=events.stream().filter(row->row.changeLiters()>0).mapToDouble(row->row.changeLiters()).sum();
        var types=new LinkedHashMap<String,Integer>();var latest=new ArrayList<EventRow>();
        for(var event:events){String type=event.changeLiters()>0?"FUEL_REFUEL":"FUEL_DRAINAGE";types.merge(type,1,Integer::sum);
            if(latest.size()<7){var sensor=byId.get(event.sensorId());latest.add(new EventRow(event.id(),type,sensor.gatewayDeviceName()==null?sensor.name():sensor.gatewayDeviceName(),String.format("Confirmed %.1f L",Math.abs(event.changeLiters())),event.time()));}}
        boolean complete=!stock.isEmpty()&&stock.values().stream().allMatch(VehicleFuelSnapshotService.Snapshot::complete);
        Double liters=complete?stock.values().stream().mapToDouble(VehicleFuelSnapshotService.Snapshot::fuelLiters).sum():null;
        boolean capacityKnown=!stock.isEmpty()&&stock.values().stream().allMatch(row->row.tankCapacityLiters()!=null);
        Double pct=liters!=null&&capacityKnown?liters/stock.values().stream().mapToDouble(VehicleFuelSnapshotService.Snapshot::tankCapacityLiters).sum()*100:null;
        var critical=tanks.stream().filter(row->row.pct()!=null&&row.pct()<30).sorted(Comparator.comparing(TankRow::pct)).toList();
        var bands=List.of(band("critical","Under 15%",tanks,0,15),band("low","15 to 30%",tanks,15,30),band("mid","30 to 50%",tanks,30,50),band("good","50 to 75%",tanks,50,75),band("full","75 to 100%",tanks,75,100.0001));
        return new Overview(start,end,new Summary((int)stock.values().stream().filter(row->row.complete()&&!row.stale()).count(),pct,liters,consumed!=null&&consumed>0&&distance!=null?distance/consumed:null,consumed,distance,filled,fills,(int)tanks.stream().filter(row->row.pct()!=null&&row.pct()<15).count(),sensors.size()),bands,(int)tanks.stream().filter(row->row.capacity()==null).count(),critical.stream().limit(7).toList(),critical.size(),types,latest);
    }
    private static Band band(String key,String label,List<TankRow> rows,double low,double high){return new Band(key,label,(int)rows.stream().filter(row->row.pct()!=null&&row.pct()>=low&&row.pct()<high).count());}
}
