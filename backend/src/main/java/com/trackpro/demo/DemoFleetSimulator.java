package com.trackpro.demo;

import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.TelemetryService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drives the demo account's vehicles along fixed Nairobi corridors through the normal ingest path, so the live map,
 * trips, history and speed alerts behave exactly as they do for real trackers. Positions are a pure function of the
 * clock: every vehicle drives out and back along its corridor, then parks with the ignition off, and a restart simply
 * resumes the same journey. Only devices inside demo-flagged accounts are ever driven.
 */
@Component
@ConditionalOnProperty(prefix="trackpro.demo.simulator",name="enabled",havingValue="true")
public class DemoFleetSimulator {
    private static final Logger log=LoggerFactory.getLogger(DemoFleetSimulator.class);
    static final long PARK_SECONDS=240;

    record Corridor(double cruiseKph,double[][] points){}
    /** Approximate road corridors (lat, lon); each vehicle drives the corridor out and back. */
    static final List<Corridor> CORRIDORS=List.of(
            new Corridor(62,new double[][]{{-1.2864,36.8172},{-1.2905,36.8220},{-1.2985,36.8248},{-1.3040,36.8260},{-1.3110,36.8330},{-1.3180,36.8400},{-1.3240,36.8480},{-1.3300,36.8600},{-1.3340,36.8700},{-1.3390,36.8850},{-1.3400,36.8950},{-1.3360,36.9100}}),
            new Corridor(48,new double[][]{{-1.2676,36.8108},{-1.2660,36.8020},{-1.2630,36.7920},{-1.2590,36.7760},{-1.2570,36.7620},{-1.2560,36.7500},{-1.2590,36.7340},{-1.2630,36.7180}}),
            new Corridor(70,new double[][]{{-1.2700,36.8370},{-1.2620,36.8410},{-1.2550,36.8450},{-1.2440,36.8540},{-1.2380,36.8660},{-1.2320,36.8780},{-1.2190,36.8870},{-1.2030,36.9030},{-1.1870,36.9190},{-1.1660,36.9400},{-1.1460,36.9600}}),
            new Corridor(42,new double[][]{{-1.3010,36.8070},{-1.3000,36.7950},{-1.2995,36.7870},{-1.3005,36.7800},{-1.2985,36.7620},{-1.3000,36.7550},{-1.3080,36.7380},{-1.3150,36.7220},{-1.3190,36.7090}}),
            new Corridor(38,new double[][]{{-1.2950,36.8650},{-1.3000,36.8560},{-1.3050,36.8500},{-1.3120,36.8600},{-1.3100,36.8700},{-1.3060,36.8750},{-1.2990,36.8720},{-1.2950,36.8650}}));

    private final JdbcTemplate jdbc;private final TelemetryService telemetry;
    public DemoFleetSimulator(JdbcTemplate jdbc,TelemetryService telemetry){this.jdbc=jdbc;this.telemetry=telemetry;}

    @Scheduled(fixedDelayString="${trackpro.demo.simulator.interval:PT20S}",initialDelayString="PT30S")
    public void tick(){
        var vehicles=jdbc.queryForList("SELECT d.imei FROM devices d JOIN organisations o ON o.id=d.organisation_id WHERE o.demo=true AND d.archived_at IS NULL ORDER BY d.imei LIMIT 20",String.class);
        Instant now=Instant.now().truncatedTo(ChronoUnit.SECONDS);
        for(int i=0;i<vehicles.size();i++){
            try{telemetry.ingestTelemetry(frame(vehicles.get(i),i,now));}
            catch(RuntimeException failure){log.warn("Demo vehicle {} frame skipped: {}",i+1,failure.getMessage());}
        }
    }

    /** The frame vehicle {@code index} reports at {@code at}; deterministic for a given index and instant. */
    public static DeviceFrame frame(String imei,int index,Instant at){
        var corridor=CORRIDORS.get(index%CORRIDORS.size());
        double[] legs=new double[corridor.points().length-1];double oneWay=0;
        for(int i=0;i<legs.length;i++){legs[i]=metres(corridor.points()[i],corridor.points()[i+1]);oneWay+=legs[i];}
        double speedMs=corridor.cruiseKph()/3.6;
        long driveSeconds=Math.max(1,Math.round(2*oneWay/speedMs));long cycle=driveSeconds+PARK_SECONDS;
        long clock=at.getEpochSecond()+index*977L; // stagger vehicles so they are never in step
        long cycles=Math.floorDiv(clock,cycle);long inCycle=Math.floorMod(clock,cycle);
        boolean driving=inCycle<driveSeconds;
        double travelled=driving?inCycle*speedMs:2*oneWay; // along the out-and-back path
        boolean returning=travelled>oneWay;double along=returning?2*oneWay-travelled:travelled;
        int leg=0;while(leg<legs.length-1&&along>legs[leg]){along-=legs[leg];leg++;}
        double[] from=corridor.points()[leg],to=corridor.points()[leg+1];
        double fraction=legs[leg]==0?0:Math.min(1,along/legs[leg]);
        double lat=from[0]+(to[0]-from[0])*fraction,lon=from[1]+(to[1]-from[1])*fraction;
        double heading=returning?bearing(to,from):bearing(from,to);
        // Traffic-like variation around the cruise speed; long straight corridors occasionally exceed 80 km/h.
        double speed=driving?Math.max(5,corridor.cruiseKph()*(1+0.35*Math.sin(clock/47.0+index))):0;
        long odometer=Math.round(cycles*2*oneWay+travelled);
        return DeviceFrame.builder().imei(imei).eventTime(at).latitude(round(lat)).longitude(round(lon)).altitudeM(1650.0)
                .speedKph(Math.round(speed*10)/10.0).headingDeg((double)Math.round(heading)).accuracyM(5.0).satellites(11)
                .ignition(driving).voltageMv(driving?13_900:12_600).gsmSignal(4).odometerM(odometer).gpsFix(true).powerCut(false).build();
    }

    static double metres(double[] a,double[] b){
        double r=6_371_000,dLat=Math.toRadians(b[0]-a[0]),dLon=Math.toRadians(b[1]-a[1]);
        double h=Math.sin(dLat/2)*Math.sin(dLat/2)+Math.cos(Math.toRadians(a[0]))*Math.cos(Math.toRadians(b[0]))*Math.sin(dLon/2)*Math.sin(dLon/2);
        return 2*r*Math.asin(Math.sqrt(h));
    }
    static double bearing(double[] a,double[] b){
        double y=Math.sin(Math.toRadians(b[1]-a[1]))*Math.cos(Math.toRadians(b[0]));
        double x=Math.cos(Math.toRadians(a[0]))*Math.sin(Math.toRadians(b[0]))-Math.sin(Math.toRadians(a[0]))*Math.cos(Math.toRadians(b[0]))*Math.cos(Math.toRadians(b[1]-a[1]));
        return (Math.toDegrees(Math.atan2(y,x))+360)%360;
    }
    private static double round(double value){return Math.round(value*1e6)/1e6;}
}
