package com.trackpro.geocode;

import com.trackpro.config.GeocodeProperties;
import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis, then database, then provider. Coordinates are rounded to four decimals before any lookup.
 * Redis and database failures degrade to the next tier; provider calls share one token bucket per instance.
 */
@Service
public class ReverseGeocodeService {
    public record Result(String label,double lat,double lon){}
    private static final Logger log=LoggerFactory.getLogger(ReverseGeocodeService.class);
    static final String MISS="-";
    static final Duration MISS_TTL=Duration.ofMinutes(10);
    private final StringRedisTemplate redis;
    private final GeocodeCacheRepository cache;
    private final ReverseGeocodeProvider provider;
    private final GeocodeProperties properties;
    private final TokenBucket bucket;

    @Autowired
    public ReverseGeocodeService(StringRedisTemplate redis,GeocodeCacheRepository cache,ReverseGeocodeProvider provider,GeocodeProperties properties){
        this(redis,cache,provider,properties,new TokenBucket(properties.capacity(),properties.rate(),System::nanoTime));
    }
    ReverseGeocodeService(StringRedisTemplate redis,GeocodeCacheRepository cache,ReverseGeocodeProvider provider,GeocodeProperties properties,TokenBucket bucket){
        this.redis=redis;this.cache=cache;this.provider=provider;this.properties=properties;this.bucket=bucket;
    }

    public static int e4(double value){return (int)Math.round(value*1e4);}
    static String key(int latE4,int lonE4){return "geocode:rev:"+latE4+":"+lonE4;}

    public Optional<Result> reverse(double lat,double lon){
        if(!Double.isFinite(lat)||!Double.isFinite(lon)||lat<-90||lat>90||lon<-180||lon>180)throw new IllegalArgumentException("Coordinates out of range");
        int latE4=e4(lat),lonE4=e4(lon);
        String key=key(latE4,lonE4);
        String cached=redisGet(key);
        if(cached!=null)return cached.equals(MISS)?Optional.empty():Optional.of(result(cached,latE4,lonE4));
        Optional<String> stored=Optional.empty();
        try{stored=cache.find(latE4,lonE4);}catch(RuntimeException unavailable){log.warn("Geocode database cache unavailable: {}",unavailable.getClass().getSimpleName());}
        if(stored.isPresent()){redisSet(key,stored.get(),properties.ttl());return Optional.of(result(stored.get(),latE4,lonE4));}
        // Disabled provider or exhausted budget: no negative caching, so a later request can still resolve.
        if(!provider.enabled()||!bucket.tryAcquire())return Optional.empty();
        var label=provider.reverse(latE4/1e4,lonE4/1e4);
        if(label.isEmpty()){redisSet(key,MISS,MISS_TTL);return Optional.empty();}
        try{cache.save(latE4,lonE4,label.get());}catch(RuntimeException unavailable){log.warn("Geocode database cache write failed: {}",unavailable.getClass().getSimpleName());}
        redisSet(key,label.get(),properties.ttl());
        return Optional.of(result(label.get(),latE4,lonE4));
    }
    private static Result result(String label,int latE4,int lonE4){return new Result(label,latE4/1e4,lonE4/1e4);}
    private String redisGet(String key){try{return redis.opsForValue().get(key);}catch(RuntimeException unavailable){return null;}}
    private void redisSet(String key,String value,Duration ttl){try{redis.opsForValue().set(key,value,ttl);}catch(RuntimeException unavailable){/* database cache remains authoritative */}}

    /** Token bucket guarding the paid provider (shared by all users of this instance). */
    static final class TokenBucket {
        private final double capacity,perNano;private final LongSupplier clock;
        private double tokens;private long last;
        TokenBucket(int capacity,double perSecond,LongSupplier clock){this.capacity=capacity;this.perNano=perSecond/1e9;this.clock=clock;this.tokens=capacity;this.last=clock.getAsLong();}
        synchronized boolean tryAcquire(){
            long now=clock.getAsLong();tokens=Math.min(capacity,tokens+(now-last)*perNano);last=now;
            if(tokens<1)return false;tokens-=1;return true;
        }
    }
}
