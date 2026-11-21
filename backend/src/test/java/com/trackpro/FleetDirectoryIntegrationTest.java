package com.trackpro;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class FleetDirectoryIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder; @Autowired DeviceRepository devices; @Autowired JdbcTemplate jdbc;
    @Autowired TelemetryEventRepository telemetry; @Autowired TripRepository trips; @Autowired DriverScoreRepository scores; @Autowired GeofenceRepository zones; @Autowired PlaceRepository places; @Autowired FleetRecordRepository records;
    record Actor(String token,UserEntity user) {}
    Actor actor() {
        String id=UUID.randomUUID().toString();var account=new OrganisationEntity();account.setName("Register "+id);account.setSlug("register-"+id);account.setAdminEmail(id+"@example.test");account.setStatus("Active");account.setVehicleLimit(50);account=organisations.saveAndFlush(account);
        var user=new UserEntity();user.setEmail(id+"@example.test");user.setDisplayName("Admin");user.setPasswordHash(encoder.encode(id));user.setEnabled(true);user.setOrganisation(account);user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow())));user=users.saveAndFlush(user);
        return new Actor("Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now()),user);
    }
    DeviceEntity device(Actor actor,boolean sim){var device=new DeviceEntity();device.setOrganisation(actor.user().getOrganisation());device.setOwner(actor.user());device.setName("Delivery");device.setDeviceType("GPS Tracker");device.setImei("71"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10_000_000_000_000L)));device.setSimNumber(sim?"08031234567":null);device.setMobileCarrier("MTN");return devices.saveAndFlush(device);}
    void report(Actor actor,DeviceEntity device,double speed){
        jdbc.execute("CREATE TABLE IF NOT EXISTS device_latest_state(device_id UUID PRIMARY KEY,event_id UUID,event_time TIMESTAMP,received_at TIMESTAMP,latitude DOUBLE,longitude DOUBLE,speed_kph DOUBLE,heading_deg DOUBLE,satellites INT,ignition BOOLEAN,voltage_mv INT,gps_fix BOOLEAN)");
        var pack=UUID.randomUUID();var now=Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,revoked,created_by,created_at) VALUES(?,?,'ADVANCED_AI',86400,false,?,?)",pack,actor.user().getOrganisation().getId(),actor.user().getId(),now);
        jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,device_id,remaining_seconds,expires_at,assigned_at) VALUES(?,?,?,?,86400,?,?)",UUID.randomUUID(),pack,pack,device.getId(),Timestamp.from(Instant.now().plusSeconds(86400)),now);
        jdbc.update("INSERT INTO device_latest_state(device_id,event_id,event_time,received_at,speed_kph,ignition) VALUES(?,?,?,?,?,true)",device.getId(),UUID.randomUUID(),now,now,speed);
    }
    @Test void cardsAndDatabaseFiltersCoverWholeFleetAndRejectForeignScope() throws Exception {
        var actor=actor();var other=actor();var moving=device(actor,true);var idle=device(actor,false);device(other,true);report(actor,moving,30);report(actor,idle,0);
        var response=http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("kind","vehicles").param("status","moving").param("size","1")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());var data=mapper.readTree(response.getContentAsString());assertEquals(1,data.path("totalElements").asInt());assertEquals("moving",data.path("content").get(0).path("status").asText());
        response=http.perform(get("/api/v1/devices/summary").header("Authorization",actor.token()).param("kind","vehicles")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());data=mapper.readTree(response.getContentAsString());assertEquals(2,data.path("total").asInt());assertEquals(1,data.path("moving").asInt());assertEquals(1,data.path("idle").asInt());
        response=http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("hasSim","false").param("carrier","MTN").param("deviceType","GPS Tracker")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertEquals(1,mapper.readTree(response.getContentAsString()).path("totalElements").asInt());
        assertEquals(403,http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("organisationId",other.user().getOrganisation().getId().toString())).andReturn().getResponse().getStatus());
    }
    @Test void bulkArchiveIsAtomicAndAccountAssignmentRequiresManagedDestination() throws Exception {
        var actor=actor();var other=actor();var own=device(actor,true);var foreign=device(other,true);
        var response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId(),foreign.getId()),"action","archive")))).andReturn().getResponse();assertEquals(404,response.getStatus(),response.getContentAsString());assertNull(devices.findById(own.getId()).orElseThrow().getArchivedAt());
        response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId()),"action","assign","organisationId",other.user().getOrganisation().getId())))).andReturn().getResponse();assertEquals(403,response.getStatus(),response.getContentAsString());
        response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId()),"action","archive")))).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertNotNull(jdbc.queryForObject("SELECT archived_at FROM devices WHERE id=?",Timestamp.class,own.getId()));
    }
    @Test void reportCatalogueRunsDistinctTypesWithScopedRecordedDataAndExports() throws Exception {
        var actor=actor();var foreign=actor();var vehicle=device(actor,true);vehicle.setVehiclePlate("REPORT 1");devices.saveAndFlush(vehicle);var other=device(foreign,true);report(actor,vehicle,30);report(foreign,other,80);
        Instant from=Instant.now().minusSeconds(600),to=Instant.now();
        for(int i=0;i<2;i++){var event=new TelemetryEvent();event.setDevice(vehicle);event.setEventTime(from.plusSeconds(20+i*200));event.setLatitude(0d);event.setLongitude(i*0.001);event.setSpeedKph(i==0?30d:0d);event.setIgnition(i==0);event.setOdometerM(1000L+i*1000);event.setGpsFix(true);telemetry.saveAndFlush(event);}
        var trip=new TripEntity();trip.setDevice(vehicle);trip.setDriver(actor.user());trip.setStartedAt(from.plusSeconds(10));trip.setEndedAt(to.minusSeconds(10));trip.setStatus("COMPLETED");trip=trips.saveAndFlush(trip);
        var score=new DriverScore();score.setTrip(trip);score.setDriver(actor.user());score.setOrganisation(actor.user().getOrganisation());score.setScore(90);scores.saveAndFlush(score);
        var place=new PlaceEntity();place.setOrganisationId(actor.user().getOrganisation().getId());place.setName("Depot");place.setLatitude(0);place.setLongitude(0);place.setRadiusM(50);places.saveAndFlush(place);
        for(int i=0;i<2;i++){var zone=new GeofenceEntity();zone.setOrganisation(actor.user().getOrganisation());zone.setName("Zone "+i);zone.setGeofenceType(GeofenceEntity.GeofenceType.CIRCLE);zone.setCenterLat(0d);zone.setCenterLng(i*0.001);zone.setRadiusM(30d);zone.setGeometryJson("{\"type\":\"Point\",\"coordinates\":["+i*0.001+",0]}");zones.saveAndFlush(zone);}
        var group=new FleetRecord();group.setName("Delivery group");group.setRecordType("VEHICLE_GROUP");group.setOrganisation(actor.user().getOrganisation());group.setCreatedBy(actor.user());group.setPayload("{\"vehicles\":[\"REPORT 1\"]}");records.saveAndFlush(group);
        var alert=new DeviceAlert();alert.setDevice(vehicle);alert.setAlertTime(from.plusSeconds(100));alert.setAlertType(com.trackpro.alert.AlertType.OVERSPEED);alert.setSeverity(com.trackpro.alert.AlertSeverity.HIGH);alert.setMessage("Scoped speeding fixture");
        jdbc.update("INSERT INTO device_alerts(id,device_id,alert_time,received_at,alert_type,severity,message,acknowledged) VALUES(?,?,?,?,?,?,?,false)",UUID.randomUUID(),vehicle.getId(),Timestamp.from(alert.getAlertTime()),Timestamp.from(to),"OVERSPEED","HIGH",alert.getMessage());
        var errors=new ArrayList<String>();
        for(String kind:com.trackpro.service.FleetReportCatalog.KINDS){
            var schema=http.perform(get("/api/v1/reports/"+kind+"/schema").header("Authorization",actor.token())).andReturn().getResponse();assertEquals(200,schema.getStatus(),kind+": "+schema.getContentAsString());
            var response=http.perform(get("/api/v1/reports/"+kind).header("Authorization",actor.token()).param("from",from.toString()).param("to",to.toString())).andReturn().getResponse();if(response.getStatus()!=200){errors.add(kind+": "+response.getContentAsString());continue;}
            var body=mapper.readTree(response.getContentAsString());assertTrue(body.path("content").isArray(),kind);for(var row:body.path("content"))assertNotEquals(other.getId().toString(),row.path("deviceId").asText(),kind);
            if(Set.of("trips","mileage","poi-visits","geofence-activity","speeding","driver-scoreboard","group-summary","engine-hours","trips-between-geofences").contains(kind)&&body.path("totalElements").asInt()==0)errors.add(kind+": missing expected fixture rows");
        }
        assertTrue(errors.isEmpty(),String.join("\n",errors));
        var export=http.perform(get("/api/v1/reports/speeding/export").header("Authorization",actor.token()).param("from",from.toString()).param("to",to.toString())).andReturn().getResponse();assertEquals(200,export.getStatus());assertTrue(export.getContentAsString().contains("Scoped speeding fixture"));
        var filtered=http.perform(get("/api/v1/reports/speeding").header("Authorization",actor.token()).param("from",from.toString()).param("to",to.toString()).param("search","no matching event")).andReturn().getResponse();assertEquals(0,mapper.readTree(filtered.getContentAsString()).path("summary").path("rows").asInt());
    }
}
