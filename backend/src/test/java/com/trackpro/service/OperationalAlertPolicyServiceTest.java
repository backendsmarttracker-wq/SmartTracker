package com.trackpro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.model.*;
import com.trackpro.repository.FleetRecordRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationalAlertPolicyServiceTest {
    final FleetRecordRepository records=mock(FleetRecordRepository.class);
    final OperationalAlertPolicyService service=new OperationalAlertPolicyService(records,new ObjectMapper());
    final OperationalAlertPolicyService.FuelPolicy defaults=new OperationalAlertPolicyService.FuelPolicy(true,15,true,10,5);
    DeviceEntity device(UUID orgId){var device=new DeviceEntity();device.setId(UUID.randomUUID());var org=new OrganisationEntity();org.setId(orgId);device.setOrganisation(org);return device;}
    FleetRecord profile(String json){var profile=new FleetRecord();profile.setActive(true);profile.setPayload(json);return profile;}
    @Test void absentPolicyKeepsExistingDefaults(){var device=device(UUID.randomUUID());assertEquals(defaults,service.fuel(device,defaults));assertEquals(new OperationalAlertPolicyService.VideoPolicy(true,AlertSeverity.LOW),service.video(device));}
    @Test void matchesDeviceWithinItsOwnOrganisationAndCachesReads(){
        UUID orgId=UUID.randomUUID();var device=device(orgId);var foreign=profile("{\"deviceId\":\""+UUID.randomUUID()+"\",\"lowEnabled\":false}");
        var own=profile("{\"deviceId\":\""+device.getId()+"\",\"lowEnabled\":true,\"lowPercent\":25,\"drainEnabled\":false,\"drainPercent\":12,\"windowMinutes\":3}");
        when(records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(orgId,"OPS_FUEL_RULE")).thenReturn(List.of(foreign,own));
        var policy=service.fuel(device,defaults);assertTrue(policy.lowEnabled());assertEquals(25,policy.lowPercent());assertFalse(policy.drainEnabled());assertEquals(3,policy.windowMinutes());assertEquals(policy,service.fuel(device,defaults));verify(records,times(1)).findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(orgId,"OPS_FUEL_RULE");
    }
    @Test void ownerScopedDeviceCannotReadAnotherOwnersPolicies(){
        var device=new DeviceEntity();device.setId(UUID.randomUUID());var owner=new UserEntity();owner.setId(UUID.randomUUID());device.setOwner(owner);
        service.fuel(device,defaults);verify(records).findByOrganisationIsNullAndCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(owner.getId(),"OPS_FUEL_RULE");verify(records,never()).findByRecordTypeOrderByUpdatedAtDesc(anyString());
    }
    @Test void cameraPolicyStoresEnabledAndSeverity(){
        UUID orgId=UUID.randomUUID();var device=device(orgId);when(records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(orgId,"OPS_VIDEO_RULE")).thenReturn(List.of(profile("{\"deviceId\":\""+device.getId()+"\",\"enabled\":true,\"minimumSeverity\":\"HIGH\"}")));
        assertEquals(new OperationalAlertPolicyService.VideoPolicy(true,AlertSeverity.HIGH),service.video(device));
    }
}
