package com.trackpro.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationsControllerTest {
    final FleetRecordRepository records=mock(FleetRecordRepository.class);
    final UserRepository users=mock(UserRepository.class);
    final DeviceRepository devices=mock(DeviceRepository.class);
    final ObjectMapper mapper=new ObjectMapper();
    final OperationsController controller=new OperationsController(records,users,devices,mapper);
    final com.trackpro.licensing.DeviceLicenceGate fuelLicences=mock(com.trackpro.licensing.DeviceLicenceGate.class);
    final UUID id=UUID.randomUUID(),orgId=UUID.randomUUID();
    final UserEntity user=new UserEntity();
    @BeforeEach void setup(){
        ReflectionTestUtils.setField(controller,"fuelLicences",fuelLicences);
        authenticate("ADMIN");user.setId(id);var org=new OrganisationEntity();org.setId(orgId);user.setOrganisation(org);
        when(users.findById(id)).thenReturn(Optional.of(user));
        when(records.saveAndFlush(any())).thenAnswer(invocation->{FleetRecord row=invocation.getArgument(0);ReflectionTestUtils.setField(row,"id",UUID.randomUUID());ReflectionTestUtils.setField(row,"createdAt",Instant.now());ReflectionTestUtils.setField(row,"updatedAt",Instant.now());return row;});
    }
    void authenticate(String role){var principal=new TrackProUserPrincipal(id,"user@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();}
    @Test void readOnlyRolesCannotCreateOperationalRecords(){authenticate("VIEWER");assertThrows(AccessDeniedException.class,()->controller.create("parts",new OperationsController.Request("Part",mapper.createObjectNode(),true)));verifyNoInteractions(records);}
    @Test void fuelPoliciesAcceptDisabledSwitchesAndRejectFractionalWindows() throws Exception {
        var sensor=new DeviceEntity();sensor.setId(UUID.randomUUID());sensor.setOrganisation(user.getOrganisation());
        when(devices.findByIdAndOwnerOrOrganisation(sensor.getId(),id,orgId)).thenReturn(Optional.of(sensor));when(devices.findById(sensor.getId())).thenReturn(Optional.of(sensor));
        var payload=mapper.createObjectNode().put("deviceId",sensor.getId().toString()).put("lowEnabled",false).put("lowPercent",25).put("drainEnabled",false).put("drainPercent",12).put("windowMinutes",5);
        var row=controller.create("fuel-rules",new OperationsController.Request("Tank alerts",payload,true));assertFalse(row.payload().path("lowEnabled").asBoolean());
        payload.put("windowMinutes",1.5);assertThrows(BadRequestException.class,()->controller.create("fuel-rules",new OperationsController.Request("Tank alerts",payload,true)));
    }
    @Test void videoPolicyRejectsNonCameraAndDuplicateDeviceRules(){
        var camera=new DeviceEntity();camera.setId(UUID.randomUUID());camera.setOrganisation(user.getOrganisation());
        when(devices.findByIdAndOwnerOrOrganisation(camera.getId(),id,orgId)).thenReturn(Optional.of(camera));
        var payload=mapper.createObjectNode().put("deviceId",camera.getId().toString()).put("enabled",true).put("minimumSeverity","HIGH");
        assertThrows(BadRequestException.class,()->controller.create("video-rules",new OperationsController.Request("Camera alerts",payload,true)));
        camera.setDeviceType("Dashcam");var existing=new FleetRecord();existing.setPayload(payload.toString());when(records.findByRecordTypeOrderByUpdatedAtDesc("OPS_VIDEO_RULE")).thenReturn(List.of(existing));
        assertThrows(BadRequestException.class,()->controller.create("video-rules",new OperationsController.Request("Camera alerts",payload,true)));verify(records,never()).saveAndFlush(any());
    }
    @Test void rejectsNegativeStockAndMissingRequiredFields() throws Exception {
        var payload=mapper.readTree("{\"sku\":\"FILTER\",\"unit\":\"each\",\"quantity\":-1,\"reorderLevel\":2,\"unitCost\":500}");
        assertThrows(BadRequestException.class,()->controller.create("parts",new OperationsController.Request("Filter",payload,true)));
        assertThrows(BadRequestException.class,()->controller.create("parts",new OperationsController.Request("Filter",mapper.createObjectNode(),true)));
        verify(records,never()).saveAndFlush(any());
    }
    @Test void cannotModifyAnotherTenantsRecord(){var row=new FleetRecord();row.setRecordType("OPS_PART");row.setCreatedBy(user);var org=new OrganisationEntity();org.setId(UUID.randomUUID());row.setOrganisation(org);var rowId=UUID.randomUUID();when(records.findById(rowId)).thenReturn(Optional.of(row));assertThrows(NotFoundException.class,()->controller.update("parts",rowId,new OperationsController.Request("Part",mapper.createObjectNode(),true)));verify(records,never()).saveAndFlush(any());}
    @Test void storesCalibrationInTheExistingSensorConversionField() throws Exception {
        var sensor=new DeviceEntity();var sensorId=UUID.randomUUID();sensor.setId(sensorId);sensor.setDeviceType("Fuel Sensor");sensor.setVehiclePlate("SMK 589 LA");
        when(devices.findByIdAndOwnerOrOrganisation(sensorId,id,orgId)).thenReturn(Optional.of(sensor));when(devices.findById(sensorId)).thenReturn(Optional.of(sensor));
        var payload=mapper.readTree("{\"deviceId\":\""+sensorId+"\",\"tankCapacityLiters\":100,\"measurementRange\":4095,\"points\":[[0,0],[2000,60],[4095,100]]}");
        controller.create("calibration",new OperationsController.Request("Tank profile",payload,true));
        var curve=mapper.readTree(sensor.getFuelCalibrationJson());assertEquals(2000,curve.get(1).path("level").asInt());assertEquals(60,curve.get(1).path("liters").asDouble());assertEquals(100d,sensor.getTankCapacityLiters());verify(devices).save(sensor);
    }
    @Test void rejectsInvalidCalibrationBeforeUpdatingDevice() throws Exception {
        var payload=mapper.readTree("{\"tankCapacityLiters\":100,\"measurementRange\":4095}");
        assertThrows(BadRequestException.class,()->OperationsController.validateCalibration(mapper.readTree("[[100,50],[90,60]]"),payload));
        assertThrows(BadRequestException.class,()->OperationsController.validateCalibration(mapper.readTree("[[0,0],[4095,120]]"),payload));
        verifyNoInteractions(devices);
    }
    FleetRecord calibrationRecord(UUID sensorId){
        var row=new FleetRecord();row.setRecordType("OPS_CALIBRATION");row.setCreatedBy(user);row.setOrganisation(user.getOrganisation());row.setPayload("{\"deviceId\":\""+sensorId+"\"}");ReflectionTestUtils.setField(row,"id",UUID.randomUUID());return row;
    }
    @Test void deletingCalibrationClearsTheSensorOnlyWhileItIsStillInScope(){
        var sensor=new DeviceEntity();var sensorId=UUID.randomUUID();sensor.setId(sensorId);sensor.setDeviceType("Fuel Sensor");sensor.setOrganisation(user.getOrganisation());sensor.setFuelCalibrationJson("[]");
        var rowId=UUID.randomUUID();when(records.findById(rowId)).thenReturn(Optional.of(calibrationRecord(sensorId)));
        when(devices.findByIdAndOwnerOrOrganisation(sensorId,id,orgId)).thenReturn(Optional.of(sensor));
        controller.delete("calibration",rowId);assertNull(sensor.getFuelCalibrationJson());verify(devices).save(sensor);
    }
    @Test void deletingAnOldAccountsCalibrationNeverClearsATransferredSensor(){
        var newOwner=new OrganisationEntity();newOwner.setId(UUID.randomUUID());
        var sensor=new DeviceEntity();var sensorId=UUID.randomUUID();sensor.setId(sensorId);sensor.setDeviceType("Fuel Sensor");sensor.setOrganisation(newOwner);sensor.setFuelCalibrationJson("[{\"level\":0,\"liters\":0}]");
        var rowId=UUID.randomUUID();var row=calibrationRecord(sensorId);when(records.findById(rowId)).thenReturn(Optional.of(row));
        when(devices.findById(sensorId)).thenReturn(Optional.of(sensor));
        when(devices.findByIdAndOwnerOrOrganisation(sensorId,id,orgId)).thenReturn(Optional.empty());
        controller.delete("calibration",rowId);
        assertNotNull(sensor.getFuelCalibrationJson());verify(devices,never()).save(any());verify(records).delete(row);
    }
}
