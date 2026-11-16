package com.trackpro.config;

import java.nio.file.*;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.*;

/** Licence and audit instants must not depend on the host zone of the JVM, driver session or container. */
class UtcRuntimeTest {
    @Test void startupPinsTheJvmDefaultZoneBeforeAnyContext()throws Exception{
        var previous=TimeZone.getDefault();var property=System.getProperty("user.timezone");
        try{
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
            var pin=com.trackpro.TrackProApplication.class.getDeclaredMethod("pinUtc");pin.setAccessible(true);pin.invoke(null);
            assertEquals("UTC",TimeZone.getDefault().toZoneId().normalized().getId().replace("Z","UTC"));
            assertEquals(0,TimeZone.getDefault().getRawOffset());assertFalse(TimeZone.getDefault().useDaylightTime());
        }finally{TimeZone.setDefault(previous);if(property==null)System.clearProperty("user.timezone");else System.setProperty("user.timezone",property);}
    }
    @Test void hibernateJdbcZoneAndContainerZoneArePinnedToUtc()throws Exception{
        var yaml=new YamlPropertiesFactoryBean();yaml.setResources(new ClassPathResource("application.yml"));
        assertEquals("UTC",yaml.getObject().getProperty("spring.jpa.properties.hibernate.jdbc.time_zone"));
        String docker=Files.readString(Path.of("Dockerfile"));
        assertTrue(docker.contains("ENV TZ=UTC"));assertTrue(docker.contains("\"-Duser.timezone=UTC\""));
    }
}
