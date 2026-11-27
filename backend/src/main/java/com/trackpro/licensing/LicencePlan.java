package com.trackpro.licensing;

import java.util.*;
import com.trackpro.exception.BadRequestException;

/** Closed catalogue. Account labels never grant device entitlements. */
public enum LicencePlan {
    BASIC_AI("Basic + AI",false,false),VIDEO_AI("Video + AI",false,true),ADVANCED_AI("Advanced + AI",true,true);
    private final String label;private final boolean fuel,video;
    LicencePlan(String label,boolean fuel,boolean video){this.label=label;this.fuel=fuel;this.video=video;}
    public String label(){return label;}
    public boolean supports(String module){return switch(module){case "fuel","can"->fuel;case "video"->video;case "control","history","reports","maintenance","ai"->true;default->false;};}
    public static LicencePlan parse(String value){
        if(value!=null)for(var plan:values())if(plan.name().equalsIgnoreCase(value)||plan.label.equalsIgnoreCase(value.trim()))return plan;
        throw new BadRequestException("Choose Basic + AI, Video + AI or Advanced + AI");
    }
    public record CatalogueEntry(String code,String name,Set<String> modules){}
    public CatalogueEntry entry(){var modules=new LinkedHashSet<>(List.of("control","history","reports","maintenance","ai"));if(fuel)modules.add("fuel");if(video)modules.add("video");return new CatalogueEntry(name(),label,Collections.unmodifiableSet(modules));}
}
