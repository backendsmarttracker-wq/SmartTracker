package com.trackpro.service;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class FuelEventEvidenceTest {
    private final Instant start=Instant.parse("2026-11-27T10:00:00Z");
    @Test void requiresContinuousPositiveEvidence(){
        assertEquals("PENDING",FuelEventEvidence.next(80,60,60,5,start,start,start,start.plusSeconds(30),1,false,true).status());
        assertEquals("CONFIRMED",FuelEventEvidence.next(80,60,60,5,start,start.plusSeconds(120),start,start.plusSeconds(180),3,false,true).status());
        assertEquals("PENDING",FuelEventEvidence.next(80,60,60,5,start,start,start,start.plusSeconds(600),3,false,true).status());
        assertEquals("PENDING",FuelEventEvidence.next(80,60,60,5,start,start.plusSeconds(120),start,start.plusSeconds(180),3,false,false).status());
    }
    @Test void baselineRecoveryIsFalseAndMissingTimeIsNotConfirmation(){
        assertEquals("FALSE",FuelEventEvidence.next(80,60,80,5,start,start,start,start.plusSeconds(60),1,false,true).status());
        assertEquals("PENDING",FuelEventEvidence.next(80,60,60,5,start,start,start,start,99,false,true).status());
    }
}
