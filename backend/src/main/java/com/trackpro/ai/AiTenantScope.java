package com.trackpro.ai;

import com.trackpro.exception.BadRequestException;
import java.util.*;

/** Request-local tenant narrowing; null means all authorised accounts, empty means none. */
public final class AiTenantScope implements AutoCloseable {
    private static final ThreadLocal<List<UUID>> CURRENT=new ThreadLocal<>();
    private final List<UUID> previous;
    private AiTenantScope(List<UUID> ids){previous=CURRENT.get();if(ids==null)CURRENT.remove();else CURRENT.set(ids);}
    public static AiTenantScope select(List<UUID> ids){if(ids!=null&&(ids.size()>100||ids.stream().anyMatch(Objects::isNull)))throw new BadRequestException("Choose at most 100 valid tenants");return new AiTenantScope(ids==null?null:ids.stream().distinct().sorted().toList());}
    public static List<UUID> current(){return CURRENT.get();}
    @Override public void close(){if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
}
