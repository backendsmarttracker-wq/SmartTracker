package com.trackpro.trip;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import com.trackpro.telemetry.GpsQualityPolicy;

/** Bounded state machine. Existing trip intervals always split uncovered runs, including empty crossings. */
public final class TripGapSegmenter {
    public record Point(Instant at,double latitude,double longitude,Double speed){}
    public record Covered(Instant from,Instant to){}
    public record Segment(Instant from,Instant to,double meters,int movingSamples){}
    public static final class State {
        public Instant start,lastMove,previousAt;
        public Double latitude,longitude,speed;
        public int moves;
        public double meters;
    }
    private final State state;
    private final List<Segment> completed=new ArrayList<>();
    public TripGapSegmenter(State state){this.state=state;}
    public State state(){return state;}
    public List<Segment> drain(){var result=List.copyOf(completed);completed.clear();return result;}
    private void finish(){
        if(state.start!=null&&state.lastMove!=null&&state.lastMove.isAfter(state.start)&&state.moves>=2&&state.meters>=300)completed.add(new Segment(state.start,state.lastMove,state.meters,state.moves));
        state.start=null;state.lastMove=null;state.moves=0;state.meters=0;
    }
    public void accept(Point point,List<Covered> covered){
        if(state.previousAt!=null&&!point.at().isAfter(state.previousAt))return;
        boolean inside=covered.stream().anyMatch(range->!point.at().isBefore(range.from())&&(range.to()==null||!point.at().isAfter(range.to())));
        boolean crossing=state.previousAt!=null&&covered.stream().anyMatch(range->range.from().isAfter(state.previousAt)&&!range.from().isAfter(point.at()));
        if(inside||crossing){finish();state.previousAt=null;state.latitude=null;state.longitude=null;state.speed=null;if(inside)return;}
        if(state.previousAt!=null&&Duration.between(state.previousAt,point.at()).compareTo(TripSegmentation.GAP)>0)finish();
        if(state.start!=null&&Duration.between(state.start,point.at()).compareTo(TripSegmentation.CAP)>0)finish();
        boolean moving=point.speed()!=null&&point.speed()>TripSegmentation.MOVING_KPH;
        if(state.start!=null&&state.previousAt!=null&&state.latitude!=null&&state.longitude!=null&&(moving||state.speed!=null&&state.speed>TripSegmentation.MOVING_KPH)){
            double seconds=Duration.between(state.previousAt,point.at()).toMillis()/1000d;
            double distance=GpsQualityPolicy.distance(state.latitude,state.longitude,point.latitude(),point.longitude());
            if(seconds>0&&seconds<=300&&distance<=seconds*250/3.6)state.meters+=distance;
        }
        if(moving){
            if(state.start==null){state.start=point.at();state.moves=0;state.meters=0;}
            else if(state.moves==1&&Duration.between(state.start,point.at()).compareTo(TripSegmentation.STOP)>0){state.start=point.at();state.moves=0;state.meters=0;}
            state.lastMove=point.at();state.moves++;
        }else if(state.lastMove!=null&&Duration.between(state.lastMove,point.at()).compareTo(TripSegmentation.STOP)>=0)finish();
        state.previousAt=point.at();state.latitude=point.latitude();state.longitude=point.longitude();state.speed=point.speed();
    }
    public void finishQuietTail(Instant now){if(state.lastMove!=null&&!state.lastMove.isAfter(now.minus(TripSegmentation.GAP)))finish();}
    public static State decode(String json,ObjectMapper mapper){
        var state=new State();if(json==null)return state;
        try{var row=mapper.readTree(json);if(row.hasNonNull("start"))state.start=Instant.parse(row.get("start").asText());if(row.hasNonNull("lastMove"))state.lastMove=Instant.parse(row.get("lastMove").asText());if(row.hasNonNull("previousAt"))state.previousAt=Instant.parse(row.get("previousAt").asText());
            if(row.hasNonNull("latitude"))state.latitude=row.get("latitude").asDouble();if(row.hasNonNull("longitude"))state.longitude=row.get("longitude").asDouble();if(row.hasNonNull("speed"))state.speed=row.get("speed").asDouble();state.moves=row.path("moves").asInt();state.meters=row.path("meters").asDouble();return state;
        }catch(Exception invalid){throw new IllegalStateException("Invalid trip reconciliation checkpoint",invalid);}
    }
    public static String encode(State state,ObjectMapper mapper){
        var row=mapper.createObjectNode();if(state.start!=null)row.put("start",state.start.toString());if(state.lastMove!=null)row.put("lastMove",state.lastMove.toString());if(state.previousAt!=null)row.put("previousAt",state.previousAt.toString());
        if(state.latitude!=null)row.put("latitude",state.latitude);if(state.longitude!=null)row.put("longitude",state.longitude);if(state.speed!=null)row.put("speed",state.speed);row.put("moves",state.moves);row.put("meters",state.meters);return row.toString();
    }
}
