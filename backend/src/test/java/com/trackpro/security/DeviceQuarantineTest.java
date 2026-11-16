package com.trackpro.security;

import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceQuarantineTest {
    final StringRedisTemplate redis=mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked") final ValueOperations<String,String> values=mock(ValueOperations.class);
    final DeviceRepository devices=mock(DeviceRepository.class);
    final OrganisationRepository organisations=mock(OrganisationRepository.class);
    final UserRepository users=mock(UserRepository.class);
    JdbcTemplate jdbc;DeviceQuarantine quarantine;
    final String imei="123456789012345";
    @BeforeEach void setup(){
        var ds=new DriverManagerDataSource("jdbc:h2:mem:quarantine_"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE device_quarantine(id UUID PRIMARY KEY,imei VARCHAR(32) UNIQUE,state VARCHAR(16),first_seen_at TIMESTAMP,last_seen_at TIMESTAMP,reviewed_at TIMESTAMP,reviewed_by UUID,device_id UUID,review_note VARCHAR(1000))");
        jdbc.execute("CREATE TABLE device_quarantine_gate(id INT PRIMARY KEY)");jdbc.update("INSERT INTO device_quarantine_gate VALUES(1)");
        quarantine=new DeviceQuarantine(jdbc,redis,devices,organisations,users,new DataSourceTransactionManager(ds),new MockEnvironment(),mock(com.trackpro.service.FleetCapacity.class));
        when(redis.opsForValue()).thenReturn(values);when(values.setIfAbsent(anyString(),eq("1"),any(Duration.class))).thenReturn(true);
        when(redis.execute(eq(AuthAbuseGuard.WINDOW),anyList())).thenReturn(1L);
    }
    void role(String role){var p=new TrackProUserPrincipal(UUID.randomUUID(),"user@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p,"",p.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    UUID pending(){quarantine.observe(imei);return jdbc.queryForObject("SELECT id FROM device_quarantine WHERE imei=?",UUID.class,imei);}
    @Test void unknownIdentityIsPendingWithoutCreatingAnyFleetDevice(){
        pending();assertEquals("PENDING",jdbc.queryForObject("SELECT state FROM device_quarantine",String.class));verifyNoInteractions(devices,organisations,users);
        when(values.setIfAbsent(anyString(),eq("1"),any(Duration.class))).thenReturn(false);quarantine.observe(imei);
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM device_quarantine",Integer.class));
    }
    @Test void exhaustedBudgetAndRedisOutageDropUnknownTraffic(){
        when(redis.execute(eq(AuthAbuseGuard.WINDOW),anyList())).thenReturn(101L);quarantine.observe(imei);
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM device_quarantine",Integer.class));
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("Unavailable"));assertDoesNotThrow(()->quarantine.observe(imei));verifyNoInteractions(devices);
    }
    @Test void pendingQueueHasAHardCapacity(){
        var rows=new ArrayList<Object[]>();for(int i=0;i<1000;i++)rows.add(new Object[]{UUID.randomUUID(),"pending-"+i,java.sql.Timestamp.from(Instant.now()),java.sql.Timestamp.from(Instant.now())});
        jdbc.batchUpdate("INSERT INTO device_quarantine(id,imei,state,first_seen_at,last_seen_at) VALUES(?,?,'PENDING',?,?)",rows);
        quarantine.observe(imei);assertEquals(1000,jdbc.queryForObject("SELECT count(*) FROM device_quarantine",Integer.class));
    }
    @Test void nonRootCannotListOrApprovePendingDevices(){
        UUID id=pending();role("ADMIN");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->quarantine.pending(100));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->quarantine.approve(id,imei,UUID.randomUUID(),null,"Tracker","Physically verified"));verifyNoInteractions(devices);
    }
    @Test void approvalRequiresExactIdentityAndMatchingOrganisationOwner(){
        UUID id=pending();role("SUPER_ADMIN");UUID orgId=UUID.randomUUID(),ownerId=UUID.randomUUID();
        var org=new OrganisationEntity();org.setId(orgId);when(organisations.findById(orgId)).thenReturn(Optional.of(org));
        var owner=new UserEntity();owner.setId(ownerId);when(users.findById(ownerId)).thenReturn(Optional.of(owner));
        assertThrows(BadRequestException.class,()->quarantine.approve(id,"wrong",orgId,null,"Tracker","Physically verified"));
        assertThrows(BadRequestException.class,()->quarantine.approve(id,imei,orgId,ownerId,"Tracker","Physically verified"));
        verify(devices,never()).saveAndFlush(any());assertEquals("PENDING",jdbc.queryForObject("SELECT state FROM device_quarantine",String.class));
    }
    @Test void approvalCreatesOneExplicitlyAssignedDeviceAndCannotRepeat(){
        UUID id=pending();role("SUPER_ADMIN");UUID orgId=UUID.randomUUID();var org=new OrganisationEntity();org.setId(orgId);
        when(organisations.findById(orgId)).thenReturn(Optional.of(org));
        when(devices.saveAndFlush(any())).thenAnswer(invocation->{DeviceEntity device=invocation.getArgument(0);assertEquals(org,device.getOrganisation());assertNull(device.getOwner());device.setId(UUID.randomUUID());return device;});
        assertNotNull(quarantine.approve(id,imei,orgId,null,"Approved tracker","Hardware identity verified"));
        assertEquals("APPROVED",jdbc.queryForObject("SELECT state FROM device_quarantine",String.class));
        assertThrows(BadRequestException.class,()->quarantine.approve(id,imei,orgId,null,"Approved tracker","Hardware identity verified"));verify(devices,times(1)).saveAndFlush(any());
    }
    @Test void rejectedIdentityCannotReappearAsPending(){
        UUID id=pending();role("SUPER_ADMIN");quarantine.reject(id,"Not an authorised tracker");quarantine.observe(imei);
        assertTrue(quarantine.pending(5000).isEmpty());verifyNoInteractions(devices);
    }
}
