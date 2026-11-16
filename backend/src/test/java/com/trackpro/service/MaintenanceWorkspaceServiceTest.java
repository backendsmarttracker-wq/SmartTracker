package com.trackpro.service;

import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaintenanceWorkspaceServiceTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final OrganisationRepository accounts=mock(OrganisationRepository.class);
    JdbcTemplate jdbc;MaintenanceWorkspaceService service;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:maintenance_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE maintenance_records(id UUID PRIMARY KEY,device_id UUID,organisation_id UUID,vehicle_plate VARCHAR(32),task VARCHAR(200),status VARCHAR(20),due_date DATE,completed_at TIMESTAMP,cost DECIMAL(12,2),notes VARCHAR(4000),created_by UUID,created_at TIMESTAMP)");
        when(scopes.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own)));
        when(accounts.existsById(own)).thenReturn(true);
        service=new MaintenanceWorkspaceService(new NamedParameterJdbcTemplate(jdbc),scopes,mock(AccountTree.class),accounts,mock(UserRepository.class),mock(MaintenanceRepository.class),mock(DeviceDirectoryService.class),mock(DeviceLicenceGate.class),mock(ApplicationEventPublisher.class),new AuditTrail(jdbc));
    }
    void record(UUID account,String task,String status){jdbc.update("INSERT INTO maintenance_records(id,organisation_id,task,status,due_date,cost,created_by,created_at) VALUES(?,?,?,?,?,?,?,?)",UUID.randomUUID(),account,task,status,java.sql.Date.valueOf(LocalDate.now()),100,actor,java.sql.Timestamp.from(Instant.now()));}
    @Test void totalsAndStatusSearchAreIndependentOfPageSize(){
        for(int i=0;i<125;i++)record(own,"Inspection "+i,i%2==0?"PENDING":"DONE");for(int i=0;i<9;i++)record(foreign,"Inspection foreign","PENDING");
        var page=service.list(PageRequest.of(0,25,Sort.by("task")),"",null,"");assertEquals(125,page.getTotalElements());assertEquals(25,page.getContent().size());
        var next=service.list(PageRequest.of(1,25,Sort.by("task")),"",List.of(own),"");assertTrue(next.getContent().stream().noneMatch(row->page.getContent().stream().anyMatch(first->first.id().equals(row.id()))));
        var completed=service.list(PageRequest.of(0,10),"Inspection",null,"DONE");assertEquals(62,completed.getTotalElements());assertEquals(10,completed.getContent().size());
    }
    @Test void emptyAndForeignSelectionsNeverWidenAndSearchTreatsWildcardsLiterally(){
        record(own,"Inspection 100%","PENDING");record(own,"Inspection other","PENDING");record(foreign,"Inspection 100%","PENDING");
        assertEquals(0,service.list(PageRequest.of(0,25),"",List.of(),"").getTotalElements());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(PageRequest.of(0,25),"",List.of(foreign),""));
        assertEquals(1,service.list(PageRequest.of(0,25),"%",null,"").getTotalElements());
    }
    @Test void rejectsUnboundedPagesInvalidSortAndStatuses(){
        assertThrows(com.trackpro.exception.BadRequestException.class,()->service.list(Pageable.unpaged(),"",null,""));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->service.list(PageRequest.of(0,201),"",null,""));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->service.list(PageRequest.of(0,25,Sort.by("unknown")),"",null,""));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->service.list(PageRequest.of(0,25),"",null,"unknown"));
    }
    @Test void reportHistoryAndAttentionShareScopeAndKeepCompletedRecordsOutOfAttention(){
        record(own,"Open service","PENDING");record(own,"Done service","DONE");record(foreign,"Foreign service","PENDING");
        var from=Instant.now().minusSeconds(3600);var to=Instant.now().plusSeconds(86400);
        assertEquals(2,service.report(from,to,null,false).size());
        assertEquals(1,service.report(from,to,null,true).size());
        assertEquals(0,service.report(from,to,List.of(),false).size());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.report(from,to,List.of(foreign),false));
    }
}
