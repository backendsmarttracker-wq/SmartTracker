package com.trackpro.service;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class MaintenanceScopeTest {
    final UserRepository users=mock(UserRepository.class);final MaintenanceRepository records=mock(MaintenanceRepository.class);
    final FleetService service=new FleetService(users,mock(OrganisationRepository.class),mock(DeviceRepository.class),records,mock(ExpenseRepository.class),mock(DocumentRepository.class),mock(VendorRepository.class),mock(ConsignerRepository.class),mock(ElockRepository.class),mock(TyreRepository.class));
    final UUID userId=UUID.randomUUID();final UserEntity user=new UserEntity();
    @BeforeEach void setup(){authenticate("ADMIN");user.setId(userId);when(users.findById(userId)).thenReturn(Optional.of(user));}
    void authenticate(String role){var principal=new TrackProUserPrincipal(userId,"test@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void personalListNeverLoadsOtherUnassignedRecords(){service.listMaintenance(Pageable.unpaged());verify(records).findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(userId,Pageable.unpaged());verify(records,never()).findByOrganisationIsNullOrderByCreatedAtDesc(any());}
    @Test void cannotEditOrDeleteAnotherTenantsWork(){var foreign=new MaintenanceRecord();var owner=new UserEntity();owner.setId(UUID.randomUUID());foreign.setCreatedBy(owner);var id=UUID.randomUUID();when(records.findById(id)).thenReturn(Optional.of(foreign));assertThrows(NotFoundException.class,()->service.updateMaintenance(id,new FleetService.MaintenanceRequest(null,null,"Oil service","PENDING",LocalDate.now(),null,null)));assertThrows(NotFoundException.class,()->service.deleteMaintenance(id));verify(records,never()).save(any());verify(records,never()).delete(any(MaintenanceRecord.class));}
    @Test void readOnlyRoleCannotCreateWork(){authenticate("VIEWER");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.createMaintenance(new FleetService.MaintenanceRequest(null,null,"Service","PENDING",null,null,null)));verifyNoInteractions(records);}
    @Test void completionIsRecordedAndClearedWhenReopened(){var row=new MaintenanceRecord();row.setCreatedBy(user);var id=UUID.randomUUID();when(records.findById(id)).thenReturn(Optional.of(row));service.updateMaintenance(id,new FleetService.MaintenanceRequest(null,null,"Service","DONE",null,null,null));assertNotNull(row.getCompletedAt());service.updateMaintenance(id,new FleetService.MaintenanceRequest(null,null,"Service","IN_PROGRESS",null,null,null));assertNull(row.getCompletedAt());}
}
