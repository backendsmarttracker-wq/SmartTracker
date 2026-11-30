package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.DeviceDirectoryService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceDirectoryServiceTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final DeviceRepository devices=mock(DeviceRepository.class);final Map<UUID,DeviceEntity> entities=new HashMap<>();
    JdbcTemplate jdbc;DeviceDirectoryService service;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:directory_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,owner_user_id UUID,name VARCHAR(120),vehicle_plate VARCHAR(32),imei VARCHAR(32),device_type VARCHAR(32),status VARCHAR(32),created_at TIMESTAMP,gateway_device_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,name VARCHAR(200))");jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");
        jdbc.update("INSERT INTO organisations VALUES(?,?)",own,"Own account");jdbc.update("INSERT INTO organisations VALUES(?,?)",foreign,"Foreign account");
        when(scopes.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,true,Set.of(own)));
        when(scopes.resolve(PlatformCapability.DEVICE_MANAGE)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own)));
        when(accounts.existsById(own)).thenReturn(true);
        when(devices.findScopedDirectoryRows(anyCollection(),anyBoolean(),anyBoolean(),any(),anyCollection())).thenAnswer(invocation->{Collection<UUID> ids=invocation.getArgument(0);boolean global=invocation.getArgument(1);Collection<UUID> permitted=invocation.getArgument(4);var result=new ArrayList<DeviceEntity>();for(UUID id:ids)if(entities.containsKey(id)&&(global||permitted.contains(entities.get(id).getOrganisation().getId())))result.add(entities.get(id));Collections.reverse(result);return result;});
        var tree=mock(AccountTree.class);when(tree.active(own)).thenReturn(true);var account=new OrganisationEntity();account.setId(own);when(accounts.findById(own)).thenReturn(Optional.of(account));
        service=new DeviceDirectoryService(new NamedParameterJdbcTemplate(jdbc),devices,new DeviceScope(scopes,accounts,tree),new PageCursor(new ObjectMapper().findAndRegisterModules()));
    }
    UUID vehicle(UUID account,String name,Instant created){
        var id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,owner_user_id,name,vehicle_plate,imei,device_type,status,created_at,gateway_device_id) VALUES(?,?,NULL,?,?,?,'tracker','Assigned',?,NULL)",id,account,name,name,"990000000000001",Timestamp.from(created));
        var entity=new DeviceEntity();entity.setId(id);entity.setName(name);entity.setImei("990000000000001");var org=new OrganisationEntity();org.setId(account);entity.setOrganisation(org);entities.put(id,entity);return id;
    }
    @Test void cursorPagesHaveNoDuplicatesWithEqualTimestampsAndNeverIncludeForeignRows(){
        var created=Instant.parse("2026-11-10T00:00:00Z");var expected=new HashSet<UUID>();for(int i=0;i<53;i++)expected.add(vehicle(own,"Own "+i,created));vehicle(foreign,"Foreign",created);
        var found=new HashSet<UUID>();String cursor=null;int pages=0;
        do{var page=service.cursor(cursor,10,"",null);pages++;assertTrue(page.content().size()<=10);for(var row:page.content())assertTrue(found.add(row.id()),"Duplicate cursor row");cursor=page.nextCursor();assertEquals(cursor!=null,page.hasMore());}while(cursor!=null);
        assertEquals(6,pages);assertEquals(expected,found);
    }
    @Test void newRowsAfterTheSnapshotFenceDoNotShiftLaterPages(){
        var created=Instant.parse("2026-11-10T00:00:00Z");for(int i=0;i<3;i++)vehicle(own,"Original "+i,created);
        var first=service.cursor(null,2,"",null);UUID added=vehicle(own,"Future",first.asOf().plusSeconds(1));
        var second=service.cursor(first.nextCursor(),2,"",null);assertEquals(1,second.content().size());assertFalse(second.content().stream().anyMatch(row->row.id().equals(added)));
    }
    @Test void cursorsCannotBeReusedAcrossSearchOrAccountPermissionChanges(){
        var created=Instant.parse("2026-11-10T00:00:00Z");for(int i=0;i<3;i++)vehicle(own,"Own "+i,created);
        var first=service.cursor(null,1,"",null);assertThrows(BadRequestException.class,()->service.cursor(first.nextCursor(),1,"changed",null));
        when(scopes.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,foreign,false,false,Set.of(foreign)));
        assertThrows(BadRequestException.class,()->service.cursor(first.nextCursor(),1,"",null));
    }
    @Test void foreignSelectionsMalformedCursorsAndUnboundedReadsAreRejected(){
        assertThrows(AccessDeniedException.class,()->service.cursor(null,10,"",List.of(foreign)));
        for(String cursor:List.of("invalid","=".repeat(50),"a".repeat(1025)))assertThrows(BadRequestException.class,()->service.cursor(cursor,10,"",null));
        assertThrows(BadRequestException.class,()->service.cursor(null,201,"",null));assertThrows(BadRequestException.class,()->service.page(Pageable.unpaged(),"",null));
    }
    @Test void numberedPagesSearchAndWriteChecksShareTheResolvedTenantBoundary(){
        var at=Instant.parse("2026-11-10T00:00:00Z");UUID allowed=vehicle(own,"Only%match",at),blocked=vehicle(foreign,"Foreign",at);
        assertEquals(1,service.page(PageRequest.of(0,20,Sort.by("name")),"%",null).getTotalElements());
        assertSame(entities.get(allowed),service.require(allowed,PlatformCapability.DEVICE_MANAGE));assertThrows(NotFoundException.class,()->service.require(blocked,PlatformCapability.DEVICE_MANAGE));
        assertEquals(0,service.page(PageRequest.of(0,20),"",List.of()).getTotalElements());
        assertThrows(BadRequestException.class,()->service.page(PageRequest.of(0,20,Sort.by("unknown")),"",null));
    }
    @Test void deviceKindsFilterOnTheServerAndCannotReuseAnotherKindsCursor(){
        var at=Instant.parse("2026-11-10T00:00:00Z");UUID vehicle=vehicle(own,"Vehicle",at),sensor=vehicle(own,"Sensor",at),camera=vehicle(own,"Camera",at);
        jdbc.update("UPDATE devices SET device_type='fuel sensor',gateway_device_id=? WHERE id=?",vehicle,sensor);
        jdbc.update("UPDATE devices SET device_type='dashcam',gateway_device_id=? WHERE id=?",vehicle,camera);
        assertEquals(1,service.page(PageRequest.of(0,20),"",null,"vehicles").getTotalElements());
        assertEquals(1,service.page(PageRequest.of(0,20),"",null,"sensors").getTotalElements());
        assertEquals(1,service.cursor(null,20,"",null,"cameras").content().size());
        var first=service.cursor(null,1,"",null,"all");assertThrows(BadRequestException.class,()->service.cursor(first.nextCursor(),1,"",null,"sensors"));
    }
}
