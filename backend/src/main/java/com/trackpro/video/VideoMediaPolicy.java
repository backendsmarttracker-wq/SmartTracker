package com.trackpro.video;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Object identities come exclusively from scoped server UUIDs, never from an uploaded filename. */
public final class VideoMediaPolicy {
    private VideoMediaPolicy(){}
    public enum Retention {
        ROUTINE(30),ALARM(90),CRITICAL(180);
        private final int days;
        Retention(int days){this.days=days;}
        public Instant expires(Instant received){return received.plus(Duration.ofDays(days));}
    }
    public enum Kind { ORIGINAL,PLAYABLE,PREVIEW_480,PREVIEW_960,PREVIEW_1920,PHOTO }
    public static String key(UUID organisation,UUID device,UUID event,Instant captured,Kind kind,String extension){
        Objects.requireNonNull(organisation);Objects.requireNonNull(device);Objects.requireNonNull(event);Objects.requireNonNull(captured);Objects.requireNonNull(kind);
        if(extension==null||!Set.of("mp4","h264","h265","jpg","png","webp","bin","wav","m4a").contains(extension))throw new IllegalArgumentException("Unsupported media extension");
        return "clips/"+organisation+"/"+DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneOffset.UTC).format(captured)+"/"+device+"/"+event+"/"+kind.name().toLowerCase(Locale.ROOT)+"."+extension;
    }
    public static Retention retention(String severity){return "CRITICAL".equalsIgnoreCase(severity)?Retention.CRITICAL:"HIGH".equalsIgnoreCase(severity)?Retention.ALARM:Retention.ROUTINE;}
}
