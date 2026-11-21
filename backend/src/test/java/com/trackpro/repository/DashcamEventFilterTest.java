package com.trackpro.repository;

import com.trackpro.model.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

/** Severity and search are applied in the query, so totals and later pages describe every matching event. */
@DataJpaTest(properties={"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test")
class DashcamEventFilterTest {
    @Autowired DeviceRepository devices;@Autowired DashcamEventRepository events;
    DashcamEvent event(DeviceEntity device,String type,String severity,int minute){
        var e=new DashcamEvent();e.setDevice(device);e.setEventType(type);e.setSeverity(severity);e.setEventTime(Instant.parse("2026-11-01T00:00:00Z").plusSeconds(minute*60L));return events.save(e);
    }
    @Test void filtersSeverityAndSearchAcrossAllPages(){
        var camera=new DeviceEntity();camera.setImei("861000000000001");camera.setName("Cab camera");camera=devices.saveAndFlush(camera);
        var other=new DeviceEntity();other.setImei("861000000000002");other.setName("Other camera");other=devices.saveAndFlush(other);
        for(int i=0;i<30;i++)event(camera,i%2==0?"HARSH_BRAKING":"DRIVER_FATIGUE",i%3==0?"CRITICAL":i%3==1?"high":"INFO",i);
        event(other,"HARSH_BRAKING","CRITICAL",0);
        events.flush();
        var incidents=events.findFiltered(camera.getId(),false,Set.of("HIGH","CRITICAL"),"%%",PageRequest.of(0,5));
        assertThat(incidents.getTotalElements()).isEqualTo(20);
        assertThat(incidents.getContent()).allMatch(e->Set.of("HIGH","CRITICAL").contains(e.getSeverity().toUpperCase()));
        var braking=events.findFiltered(camera.getId(),true,Set.of(""),"%harsh brak%",PageRequest.of(1,10));
        assertThat(braking.getTotalElements()).isEqualTo(15);assertThat(braking.getContent()).hasSize(5).allMatch(e->e.getEventType().equals("HARSH_BRAKING"));
        assertThat(events.findFiltered(camera.getId(),false,Set.of("CRITICAL"),"%fatigue%",PageRequest.of(0,50)).getTotalElements()).isEqualTo(5);
        assertThat(events.findFiltered(camera.getId(),true,Set.of(""),"%!%%",PageRequest.of(0,50)).getTotalElements()).as("Escaped wildcard is literal").isZero();
    }
}
