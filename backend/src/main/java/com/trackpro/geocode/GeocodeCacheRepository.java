package com.trackpro.geocode;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Durable label cache keyed by coordinates rounded to four decimals (about 11 m). */
@Repository
public class GeocodeCacheRepository {
    private final JdbcTemplate jdbc;
    public GeocodeCacheRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public Optional<String> find(int latE4,int lonE4){
        return jdbc.query("SELECT label FROM geocode_cache WHERE lat_e4=? AND lon_e4=?",(row,i)->row.getString(1),latE4,lonE4).stream().findFirst();
    }
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void save(int latE4,int lonE4,String label){
        jdbc.update("INSERT INTO geocode_cache(lat_e4,lon_e4,label) VALUES(?,?,?) ON CONFLICT (lat_e4,lon_e4) DO NOTHING",latE4,lonE4,label);
    }
}
