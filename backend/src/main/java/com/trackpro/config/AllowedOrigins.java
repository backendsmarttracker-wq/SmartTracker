package com.trackpro.config;

import java.net.URI;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public final class AllowedOrigins {
    private final List<String> values;
    public AllowedOrigins(Environment environment){
        boolean production=Arrays.asList(environment.getActiveProfiles()).contains("prod");
        String raw=environment.getProperty("TRACKPRO_ALLOWED_ORIGINS","");
        if(raw.isBlank()){
            if(production)throw new IllegalStateException("TRACKPRO_ALLOWED_ORIGINS is required in prod");
            raw="http://localhost:3000,http://127.0.0.1:3000";
        }
        var result=new ArrayList<String>();
        for(String value:raw.split(",",-1)){
            value=value.trim();
            try{
                var uri=URI.create(value);String scheme=uri.getScheme();
                if(value.isEmpty()||uri.getHost()==null||value.contains("*")||uri.getUserInfo()!=null
                        ||uri.getRawQuery()!=null||uri.getFragment()!=null||uri.getPath()!=null&&!uri.getPath().isEmpty()
                        ||!("https".equals(scheme)||!production&&"http".equals(scheme)))throw new IllegalArgumentException();
            }catch(IllegalArgumentException invalid){throw new IllegalStateException("TRACKPRO_ALLOWED_ORIGINS must contain exact allowed HTTPS origins in prod; wildcards and credentials are forbidden");}
            result.add(value);
        }
        values=List.copyOf(new LinkedHashSet<>(result));
    }
    public List<String> values(){return values;}
    public String[] array(){return values.toArray(String[]::new);}
}
