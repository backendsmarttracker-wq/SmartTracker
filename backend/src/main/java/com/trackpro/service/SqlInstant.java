package com.trackpro.service;
import java.time.*;
public final class SqlInstant {
    private SqlInstant(){}
    public static Instant read(Object value){
        if(value instanceof Instant at)return at;
        if(value instanceof java.sql.Timestamp at)return at.toInstant();
        if(value instanceof OffsetDateTime at)return at.toInstant();
        if(value instanceof LocalDateTime at)return at.toInstant(ZoneOffset.UTC);
        throw new IllegalArgumentException("Expected a database timestamp");
    }
}
