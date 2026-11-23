package com.trackpro.geocode;

import java.util.*;
import org.springframework.stereotype.Service;

/** One lookup per distinct coordinate per report; shares the fleet cache and provider budget. */
@Service
public class ReportLocationService {
    private final ReverseGeocodeService geocode;
    public ReportLocationService(ReverseGeocodeService geocode){this.geocode=geocode;}
    public List<Map<String,Object>> enrich(List<Map<String,Object>> rows){
        var labels=new HashMap<String,String>();
        for(var row:rows){
            if(!(row.get("latitude") instanceof Number latitude)||!(row.get("longitude") instanceof Number longitude))continue;
            double lat=latitude.doubleValue(),lon=longitude.doubleValue();
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180||(lat==0&&lon==0))continue;
            String key=ReverseGeocodeService.e4(lat)+":"+ReverseGeocodeService.e4(lon);
            String label=labels.computeIfAbsent(key,ignored->geocode.reverse(lat,lon).map(ReverseGeocodeService.Result::label)
                .orElseGet(()->String.format(Locale.ROOT,"%.6f, %.6f",lat,lon)));
            row.put("location",label);
        }
        return rows;
    }
}
