package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.NotFoundException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.DeviceDirectoryService;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoMediaServiceTest {
    final UUID organisation=UUID.randomUUID(),deviceId=UUID.randomUUID(),id=UUID.randomUUID();
    VideoMediaCatalogue catalogue;VideoStorage storage;DeviceDirectoryService directory;DeviceLicenceGate licences;DeviceEntity device;VideoMediaService service;
    @BeforeEach void setup(){
        catalogue=mock(VideoMediaCatalogue.class);storage=mock(VideoStorage.class);directory=mock(DeviceDirectoryService.class);licences=mock(DeviceLicenceGate.class);
        device=mock(DeviceEntity.class,RETURNS_DEEP_STUBS);when(device.getId()).thenReturn(deviceId);when(device.getDeviceType()).thenReturn("Dashcam");when(device.getOrganisation().getId()).thenReturn(organisation);
        when(directory.require(deviceId,PlatformCapability.DEVICE_READ)).thenReturn(device);
        service=new VideoMediaService(catalogue,storage,directory,licences,mock(JdbcTemplate.class),mock(PlatformTransactionManager.class),new ObjectMapper());
        row("STORED",Instant.now().plusSeconds(3600),false);
    }
    void row(String state,Instant expires,boolean hold){when(catalogue.find(id)).thenReturn(java.util.Optional.of(new VideoMediaCatalogue.Row(id,organisation,deviceId,"server-key","video/mp4",100,"sha",null,Instant.now().minusSeconds(60),expires,hold,state,null,null)));}
    @Test void foreignScopeCannotMintALink(){
        when(directory.require(deviceId,PlatformCapability.DEVICE_READ)).thenThrow(new org.springframework.security.access.AccessDeniedException("outside scope"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.link(id));verifyNoInteractions(storage,licences);
    }
    @Test void ownershipBoundaryAndOrganisationMismatchHideOldEvidence(){
        when(device.getDataVisibleFrom()).thenReturn(Instant.now());assertThrows(NotFoundException.class,()->service.link(id));verifyNoInteractions(storage);
        when(device.getDataVisibleFrom()).thenReturn(null);when(device.getOrganisation().getId()).thenReturn(UUID.randomUUID());assertThrows(NotFoundException.class,()->service.link(id));verifyNoInteractions(storage);
    }
    @Test void licenceIsRequiredBeforeSigning(){
        doThrow(new org.springframework.security.access.AccessDeniedException("licence required")).when(licences).require(deviceId,"video");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.link(id));verifyNoInteractions(storage);
    }
    @Test void pendingAndExpiredMediaNeverGetLinks(){
        row("RETRY",Instant.now().plusSeconds(3600),false);assertEquals(503,assertThrows(ResponseStatusException.class,()->service.link(id)).getStatusCode().value());
        row("STORED",Instant.now().minusSeconds(1),false);assertEquals(410,assertThrows(ResponseStatusException.class,()->service.link(id)).getStatusCode().value());verifyNoInteractions(storage);
    }
    @Test void linkLifetimeCannotOutliveRetentionAndHeldEvidenceStillPlays(){
        row("STORED",Instant.now().plusSeconds(60),false);when(storage.presignedGet(eq("server-key"),any(Duration.class))).thenReturn("https://private.example/signed");
        var link=service.link(id);assertTrue(link.expiresAt().isBefore(Instant.now().plusSeconds(61)));
        verify(storage).presignedGet(eq("server-key"),argThat(duration->!duration.isNegative()&&!duration.isZero()&&duration.compareTo(Duration.ofSeconds(60))<=0));
        row("STORED",Instant.now().minusSeconds(3600),true);assertNotNull(service.link(id));verify(storage).presignedGet("server-key",VideoStorage.LINK_LIFETIME);
    }
    @Test void providerFailureDoesNotExposeCredentials(){
        when(storage.presignedGet(anyString(),any(Duration.class))).thenThrow(new IllegalStateException("secret signed URL"));
        var failure=assertThrows(ResponseStatusException.class,()->service.link(id));assertEquals(503,failure.getStatusCode().value());assertFalse(failure.toString().contains("secret"));assertNull(failure.getCause());
    }
    @Test void ordinaryViewerCannotSetLegalHold(){
        var principal=new com.trackpro.security.TrackProUserPrincipal(UUID.randomUUID(),"viewer@example.test","",true,java.util.List.of("USER"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,null,java.util.List.of()));
        try{assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.hold(id,true,"Investigation"));verifyNoInteractions(storage,directory,licences);}
        finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    }
}
