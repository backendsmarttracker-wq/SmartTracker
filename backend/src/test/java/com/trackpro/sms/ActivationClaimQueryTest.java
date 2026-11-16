package com.trackpro.sms;

import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test")
class ActivationClaimQueryTest {
    @Autowired DeviceRepository devices;
    @Test void retryClaimSucceedsOnceAndMovesTheAttemptOutOfTheTimeoutWindow(){
        var d=new DeviceEntity();d.setImei("99"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Activation fixture");
        d.setActivationStatus("PENDING");d.setActivationAttempts(0);d.setActivationAttemptedAt(Instant.now().minusSeconds(3600));d=devices.saveAndFlush(d);
        var cutoff=Instant.now().minusSeconds(600);
        assertEquals(1,devices.claimActivationRetry(d.getId(),0,cutoff,Instant.now()));
        assertEquals(0,devices.claimActivationRetry(d.getId(),0,cutoff,Instant.now()),"A second instance observing the same attempt loses");
        assertEquals(0,devices.claimActivationRetry(d.getId(),1,cutoff,Instant.now()),"The in-flight attempt is not timed out yet");
        assertEquals(0,devices.markActivationUnreachable(d.getId(),1,cutoff));
        assertEquals(1,devices.markActivationUnreachable(d.getId(),1,Instant.now().plusSeconds(60)));
        assertEquals(0,devices.claimActivationRetry(d.getId(),1,Instant.now().plusSeconds(60),Instant.now()),"Only PENDING devices can be claimed");
    }
}
