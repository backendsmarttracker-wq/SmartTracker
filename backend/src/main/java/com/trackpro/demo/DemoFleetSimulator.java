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
 * Drives the demo account's vehicles along fixed Lagos corridors through the normal ingest path, so the live map,
 * trips, history and speed alerts behave exactly as they do for real trackers. Positions are a pure function of the
 * clock: every vehicle drives out and back along its corridor, then parks with the ignition off, and a restart simply
 * resumes the same journey. Only devices inside demo-flagged accounts are ever driven.
 */
@Component
@ConditionalOnProperty(prefix="trackpro.demo.simulator",name="enabled",havingValue="true")
public class DemoFleetSimulator {
    private static final Logger log=LoggerFactory.getLogger(DemoFleetSimulator.class);
    static final long PARK_SECONDS=240;
    /** 1 Nov 2026 00:00 UTC: the odometer counts from here, so readings stay in a realistic range. */
    static final long DEMO_EPOCH_SECONDS=1_793_491_200L;
    static final long[] STARTING_ODOMETER_M={48_210_000L,61_540_000L,23_870_000L,35_120_000L,112_660_000L};

    record Corridor(double cruiseKph,double[][] points){}
    /** Approximate Lagos road corridors (lat, lon); each vehicle drives the corridor out and back. */
    static final List<Corridor> CORRIDORS=List.of(
            // Third Mainland Bridge: Oworonshoki to Adeniji Adele (Lagos Island)
            new Corridor(62,new double[][]{{6.5530,3.3920},{6.5390,3.3960},{6.5200,3.4010},{6.5000,3.4040},{6.4800,3.4030},{6.4650,3.3990},{6.4570,3.3950}}),
            // Ikorodu Road: Ojota to Obalende via Maryland, Yaba and Ebute Metta
            new Corridor(48,new double[][]{{6.5870,3.3800},{6.5720,3.3670},{6.5560,3.3670},{6.5400,3.3720},{6.5170,3.3780},{6.5000,3.3800},{6.4820,3.3850},{6.4610,3.4020}}),
            // Lekki-Epe Expressway: Lekki Phase 1 to Ajah
            new Corridor(70,new double[][]{{6.4470,3.4720},{6.4440,3.4900},{6.4400,3.5080},{6.4380,3.5250},{6.4400,3.5420},{6.4450,3.5600},{6.4560,3.5800},{6.4660,3.5960}}),
            // Agege Motor Road: Oshodi to Agege
            new Corridor(42,new double[][]{{6.5560,3.3430},{6.5650,3.3390},{6.5790,3.3320},{6.5930,3.3260},{6.6060,3.3200},{6.6190,3.3180},{6.6280,3.3210}}),
            // Apapa-Oshodi Expressway: Apapa port to Oshodi
            new Corridor(38,new double[][]{{6.4500,3.3640},{6.4610,3.3590},{6.4760,3.3500},{6.4930,3.3440},{6.5110,3.3400},{6.5300,3.3410},{6.5480,3.3420}}));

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
        // A believable odometer: a per-vehicle starting reading plus the distance driven since the demo epoch.
        long sinceEpoch=Math.max(0,cycles-Math.floorDiv(DEMO_EPOCH_SECONDS+index*977L,cycle));
        long odometer=Math.round(STARTING_ODOMETER_M[index%STARTING_ODOMETER_M.length]+sinceEpoch*2*oneWay+travelled);
        return DeviceFrame.builder().imei(imei).eventTime(at).latitude(round(lat)).longitude(round(lon)).altitudeM(40.0)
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
