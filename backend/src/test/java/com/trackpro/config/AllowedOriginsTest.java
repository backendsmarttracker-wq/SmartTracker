package com.trackpro.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.*;
import org.springframework.web.cors.DefaultCorsProcessor;
import static org.junit.jupiter.api.Assertions.*;

class AllowedOriginsTest {
    MockEnvironment production(String origins){var env=new MockEnvironment().withProperty("TRACKPRO_ALLOWED_ORIGINS",origins);env.setActiveProfiles("prod");return env;}
    @Test void prodRequiresExactHttpsOriginsAndRejectsWildcardsOrEmbeddedCredentials(){
        for(String value:new String[]{"","https://*.vercel.app","http://smarttracker.cloud","https://user:pass@example.test","https://smarttracker.cloud/path","null","https://smarttracker.cloud,"})
            assertThrows(IllegalStateException.class,()->new AllowedOrigins(production(value)));
    }
    @Test void allowedOriginsAreExplicitAndDeduplicated(){var allowed=new AllowedOrigins(production("https://smarttracker.cloud,https://www.smarttracker.cloud,https://smarttracker.cloud"));assertEquals(2,allowed.values().size());}
    @Test void foreignPreviewOriginCannotPassCors()throws Exception{
        var policy=new AllowedOrigins(production("https://smarttracker.cloud"));
        var source=new SecurityConfig().corsConfigurationSource(policy);
        for(String origin:new String[]{"https://smarttracker.cloud","https://unlisted-preview.vercel.app"}){
            var request=new MockHttpServletRequest("GET","/api/v1/users/me");request.addHeader("Origin",origin);
            var response=new MockHttpServletResponse();boolean accepted=new DefaultCorsProcessor().processRequest(source.getCorsConfiguration(request),request,response);
            assertEquals(origin.equals("https://smarttracker.cloud"),accepted);
            assertFalse("*".equals(response.getHeader("Access-Control-Allow-Origin")));
        }
    }
}
