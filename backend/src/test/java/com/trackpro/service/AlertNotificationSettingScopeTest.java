package com.trackpro.service;

import com.trackpro.dto.alert.AlertNotificationSettingRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AlertNotificationSettingScopeTest {
    final AlertNotificationSettingRepository settings=mock(AlertNotificationSettingRepository.class);
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);
    final UserRepository users=mock(UserRepository.class);
    final AlertNotificationSettingService service=new AlertNotificationSettingService(settings,directory,users);
    final UUID actor=UUID.randomUUID(),device=UUID.randomUUID();
    @org.junit.jupiter.api.BeforeEach void authenticate(){
        var principal=new TrackProUserPrincipal(actor,"fixture@example.test","",true,List.of("TENANT_ADMIN"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
    }
    @org.junit.jupiter.api.AfterEach void clearAuthentication(){org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    AlertNotificationSettingRequest request(List<UUID> ids){return new AlertNotificationSettingRequest("Overspeed","all","all",ids,true,false,true,true,false);}
    @Test void descendantAndRootVehicleChoicesUseTheSharedAccountPolicy(){
        var user=new UserEntity();user.setId(actor);when(users.findById(actor)).thenReturn(Optional.of(user));
        when(settings.save(any())).thenAnswer(call->call.getArgument(0));
        {
            var result=service.saveMine("overspeed",request(List.of(device,device)));
            assertEquals(List.of(device),result.vehicleIds());verify(directory,times(1)).require(device,PlatformCapability.DEVICE_READ);
        }
    }
    @Test void excessiveSelectionIsRejectedBeforeAnyDeviceLookupsOrWrites(){
        var user=new UserEntity();user.setId(actor);when(users.findById(actor)).thenReturn(Optional.of(user));
        {
            assertThrows(BadRequestException.class,()->service.saveMine("overspeed",request(Collections.nCopies(201,device))));
            verifyNoInteractions(directory);verify(settings,never()).save(any());
        }
    }
}
