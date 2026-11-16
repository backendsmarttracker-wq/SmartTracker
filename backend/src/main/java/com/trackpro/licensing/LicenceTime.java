package com.trackpro.licensing;

import java.time.*;

/**
 * Licence instants are bound as explicit UTC offsets so a JDBC driver never re-derives them from the
 * JVM default zone (an ambiguous daylight-saving wall-clock hour would otherwise shift by an hour).
 * Columns are timestamptz since V57.
 */
public final class LicenceTime {
    private LicenceTime(){}
    public static OffsetDateTime bind(Instant instant){return instant==null?null:instant.atOffset(ZoneOffset.UTC);}
    public static Instant read(Object value){
        if(value==null)return null;
        if(value instanceof java.sql.Timestamp time)return time.toInstant();
        if(value instanceof OffsetDateTime time)return time.toInstant();
        if(value instanceof ZonedDateTime time)return time.toInstant();
        if(value instanceof Instant time)return time;
        throw new IllegalStateException("Unsupported licence time value "+value.getClass().getSimpleName());
    }
}
