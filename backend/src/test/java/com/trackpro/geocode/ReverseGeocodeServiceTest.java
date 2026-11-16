package com.trackpro.geocode;

import com.trackpro.config.GeocodeProperties;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReverseGeocodeServiceTest {
    @SuppressWarnings("unchecked") final ValueOperations<String,String> values=mock(ValueOperations.class);
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);
    final GeocodeCacheRepository cache=mock(GeocodeCacheRepository.class);
    final ReverseGeocodeProvider provider=mock(ReverseGeocodeProvider.class);
    final GeocodeProperties properties=new GeocodeProperties("server-token",null,5.0,2,null,null,Duration.ofDays(30));
    final AtomicLong clock=new AtomicLong();
    ReverseGeocodeService service(){
        when(redis.opsForValue()).thenReturn(values);
        return new ReverseGeocodeService(redis,cache,provider,properties,new ReverseGeocodeService.TokenBucket(2,5.0,clock::get));
    }

    @Test void roundsToFourDecimalsBeforeEveryLookup(){
        assertEquals(65244,ReverseGeocodeService.e4(6.524379));
        assertEquals(-33792,ReverseGeocodeService.e4(-3.379206));
        assertEquals(1,ReverseGeocodeService.e4(0.00005));
        var geocode=service();when(values.get("geocode:rev:65244:33792")).thenReturn("Cached street");
        var hit=geocode.reverse(6.524379,3.379206).orElseThrow();
        assertEquals("Cached street",hit.label());assertEquals(6.5244,hit.lat(),1e-9);assertEquals(3.3792,hit.lon(),1e-9);
        // Another point inside the same ~11 m cell reuses the same entry.
        assertEquals("Cached street",geocode.reverse(6.52441,3.37924).orElseThrow().label());
        verifyNoInteractions(cache,provider);
    }
    @Test void databaseHitWarmsRedisWithoutCallingTheProvider(){
        var geocode=service();when(cache.find(65244,33792)).thenReturn(Optional.of("Stored street"));
        assertEquals("Stored street",geocode.reverse(6.52441,3.37921).orElseThrow().label());
        verify(values).set("geocode:rev:65244:33792","Stored street",Duration.ofDays(30));
        verifyNoInteractions(provider);
    }
    @Test void missCallsProviderWithRoundedCoordinatesAndStoresBothTiers(){
        var geocode=service();when(cache.find(anyInt(),anyInt())).thenReturn(Optional.empty());
        when(provider.enabled()).thenReturn(true);when(provider.reverse(6.5244,3.3792)).thenReturn(Optional.of("Resolved street"));
        assertEquals("Resolved street",geocode.reverse(6.524379,3.379206).orElseThrow().label());
        verify(provider).reverse(6.5244,3.3792);
        verify(cache).save(65244,33792,"Resolved street");
        verify(values).set("geocode:rev:65244:33792","Resolved street",Duration.ofDays(30));
    }
    @Test void disabledProviderReturnsEmptyWithoutNegativeCaching(){
        var geocode=service();when(cache.find(anyInt(),anyInt())).thenReturn(Optional.empty());when(provider.enabled()).thenReturn(false);
        assertTrue(geocode.reverse(1,1).isEmpty());
        verify(provider,never()).reverse(anyDouble(),anyDouble());
        verify(values,never()).set(anyString(),anyString(),any(Duration.class));
        verify(cache,never()).save(anyInt(),anyInt(),anyString());
    }
    @Test void unresolvedPointIsNegativeCachedOnlyBrieflyInRedis(){
        var geocode=service();when(cache.find(anyInt(),anyInt())).thenReturn(Optional.empty());
        when(provider.enabled()).thenReturn(true);when(provider.reverse(anyDouble(),anyDouble())).thenReturn(Optional.empty());
        assertTrue(geocode.reverse(1,1).isEmpty());
        verify(values).set("geocode:rev:10000:10000",ReverseGeocodeService.MISS,ReverseGeocodeService.MISS_TTL);
        verify(cache,never()).save(anyInt(),anyInt(),anyString());
        when(values.get("geocode:rev:10000:10000")).thenReturn(ReverseGeocodeService.MISS);
        assertTrue(geocode.reverse(1,1).isEmpty());verify(provider,times(1)).reverse(anyDouble(),anyDouble());
    }
    @Test void globalTokenBucketLimitsProviderCallsAndRefills(){
        var geocode=service();when(cache.find(anyInt(),anyInt())).thenReturn(Optional.empty());
        when(provider.enabled()).thenReturn(true);when(provider.reverse(anyDouble(),anyDouble())).thenReturn(Optional.of("Street"));
        assertTrue(geocode.reverse(1,1).isPresent());assertTrue(geocode.reverse(2,2).isPresent());
        assertTrue(geocode.reverse(3,3).isEmpty(),"burst of two exhausted");
        verify(values,never()).set(eq("geocode:rev:30000:30000"),anyString(),any(Duration.class));
        clock.addAndGet(Duration.ofMillis(200).toNanos());
        assertTrue(geocode.reverse(3,3).isPresent());verify(provider,times(3)).reverse(anyDouble(),anyDouble());
    }
    @Test void redisAndDatabaseFailuresDegradeToTheNextTier(){
        var geocode=service();when(values.get(anyString())).thenThrow(new IllegalStateException("redis down"));
        when(cache.find(anyInt(),anyInt())).thenThrow(new IllegalStateException("db down"));
        when(provider.enabled()).thenReturn(true);when(provider.reverse(anyDouble(),anyDouble())).thenReturn(Optional.of("Street"));
        doThrow(new IllegalStateException("redis down")).when(values).set(anyString(),anyString(),any(Duration.class));
        assertEquals("Street",geocode.reverse(1,1).orElseThrow().label());
    }
    @Test void rejectsOutOfRangeCoordinates(){
        var geocode=service();
        assertThrows(IllegalArgumentException.class,()->geocode.reverse(91,0));
        assertThrows(IllegalArgumentException.class,()->geocode.reverse(0,-181));
        assertThrows(IllegalArgumentException.class,()->geocode.reverse(Double.NaN,0));
    }
    @Test void blankTokenDisablesTheProviderAndToStringHidesIt(){
        assertFalse(new GeocodeProperties(" ",null,null,null,null,null,null).providerEnabled());
        assertFalse(new MapboxReverseGeocodeProvider(new GeocodeProperties(null,null,null,null,null,null,null)).enabled());
        assertTrue(new MapboxReverseGeocodeProvider(new GeocodeProperties(null,null,null,null,null,null,null)).reverse(1,1).isEmpty());
        assertFalse(properties.toString().contains("server-token"));
    }
}
