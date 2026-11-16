package com.trackpro.controller;

import com.trackpro.geocode.ReverseGeocodeService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/geocode")
public class GeocodeController {
    private final ReverseGeocodeService geocode;
    public GeocodeController(ReverseGeocodeService geocode){this.geocode=geocode;}

    /** 200 {label,lat,lon} with rounded coordinates; 204 when disabled, rate limited or unresolved. */
    @GetMapping("/reverse")
    public ResponseEntity<ReverseGeocodeService.Result> reverse(@RequestParam double lat,@RequestParam double lon){
        try{
            return geocode.reverse(lat,lon).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.noContent().build());
        }catch(IllegalArgumentException invalid){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Coordinates out of range");}
    }
}
