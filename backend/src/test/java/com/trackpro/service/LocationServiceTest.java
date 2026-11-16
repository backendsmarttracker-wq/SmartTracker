package com.trackpro.service;

import com.trackpro.dto.location.LocationIngestRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.PlatformCapability;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class LocationServiceTest {
    final DeviceRepository devices=mock(DeviceRepository.class);
    final LocationRepository locations=mock(LocationRepository.class);
    final SimpMessagingTemplate messages=mock(SimpMessagingTemplate.class);
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);
    final FleetReadScope fleet=mock(FleetReadScope.class);
    final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final LocationService service=new LocationService(devices,locations,messages,directory,fleet,licences);
    final UUID id=UUID.randomUUID();
    @Test void latestAndHistoryRequireCanonicalAccessAndCurrentFeature(){
        service.latestForMyDevices();verify(fleet).devices(null,"control","all");verifyNoInteractions(devices);
        var from=Instant.now().minusSeconds(600);var to=Instant.now();
        assertTrue(service.historyForMyDevice(id,from,to).isEmpty());
        verify(directory).require(id,PlatformCapability.DEVICE_READ);verify(licences).require(id,"history");
        assertThrows(BadRequestException.class,()->service.historyForMyDevice(id,from,to.plusSeconds(32L*86400)));
    }
    @Test void rollbackCannotPublishAStoredLocation(){
        var device=new DeviceEntity();device.setId(id);when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(device);
        when(locations.save(any())).thenAnswer(call->call.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setActualTransactionActive(true);
        try{
            service.ingestForMyDevice(id,new LocationIngestRequest(Instant.now(),6.5,3.3,0d,0d,2d));
            verifyNoInteractions(messages);
            // Rollback does not invoke afterCommit.
            for(var synchronization:TransactionSynchronizationManager.getSynchronizations())synchronization.afterCompletion(1);
            verifyNoInteractions(messages);
        }finally{TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);}
        verify(licences).require(id,"control");
    }
    @Test void bufferedPriorAccountLocationIsStoredWithoutLivePublication(){
        var device=new DeviceEntity();device.setId(id);device.setDataVisibleFrom(Instant.now());
        when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(device);when(locations.save(any())).thenAnswer(call->call.getArgument(0));
        service.ingestForMyDevice(id,new LocationIngestRequest(Instant.now().minusSeconds(600),6.5,3.3,0d,0d,2d));
        verify(locations).save(any());verifyNoInteractions(messages);
    }
    @Test void futureOrNonFiniteLocationNeverReachesStorage(){
        when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(new DeviceEntity());
        assertThrows(BadRequestException.class,()->service.ingestForMyDevice(id,new LocationIngestRequest(Instant.now().plusSeconds(600),6.5,3.3,null,null,null)));
        assertThrows(BadRequestException.class,()->service.ingestForMyDevice(id,new LocationIngestRequest(Instant.now(),Double.NaN,3.3,null,null,null)));
        verifyNoInteractions(locations,messages);
    }
}
