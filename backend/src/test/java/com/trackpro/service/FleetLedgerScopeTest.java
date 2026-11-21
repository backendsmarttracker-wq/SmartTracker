package com.trackpro.service;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FleetLedgerScopeTest {
    final UserRepository users=mock(UserRepository.class);final DeviceRepository devices=mock(DeviceRepository.class);final ExpenseRepository expenses=mock(ExpenseRepository.class);final DocumentRepository documents=mock(DocumentRepository.class);final VendorRepository vendors=mock(VendorRepository.class);final ConsignerRepository consigners=mock(ConsignerRepository.class);final ElockRepository locks=mock(ElockRepository.class);final TyreRepository tyres=mock(TyreRepository.class);
    final FleetService service=new FleetService(users,mock(OrganisationRepository.class),devices,mock(MaintenanceRepository.class),expenses,documents,vendors,consigners,locks,tyres);final UUID id=UUID.randomUUID(),userId=UUID.randomUUID();final UserEntity user=new UserEntity();
    @BeforeEach void prepare(){login("ADMIN");user.setId(userId);when(users.findById(userId)).thenReturn(Optional.of(user));}
    void login(String role){var principal=new TrackProUserPrincipal(userId,"qa@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void personalListsNeverIncludeAllUnassignedRecords(){var page=Pageable.unpaged();service.listExpenses(page);service.listDocuments(page);service.listVendors(page);service.listConsigners(page);service.listTyres(page);service.listElocks(page);verify(expenses).findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(userId,page);verify(documents).findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(userId,page);verify(vendors).findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(userId,page);verify(consigners).findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(userId,page);verify(tyres).findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(userId,page);verify(locks).findPersonal(userId,page);}
    @Test void selectedAccountsAreValidatedAndFilteredServerSide(){
        var scope=mock(com.trackpro.security.DeviceScope.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"accountScopes",scope);
        UUID account=UUID.randomUUID(),foreign=UUID.randomUUID();var page=org.springframework.data.domain.PageRequest.of(1,25);
        when(scope.resolve(List.of(account))).thenReturn(new com.trackpro.security.DeviceScope.Selection(userId,false,false,Set.of(account)));
        when(scope.resolve(List.of(foreign))).thenThrow(new org.springframework.security.access.AccessDeniedException("Selected account is unavailable"));
        service.listExpenses(page,List.of(account));service.listDocuments(page,List.of(account));service.listVendors(page,List.of(account));service.listConsigners(page,List.of(account));service.listTyres(page,List.of(account));service.listElocks(page,List.of(account));
        verify(expenses).findByOrganisationIdInOrderByExpenseDateDesc(Set.of(account),page);verify(documents).findByOrganisationIdInOrderByExpiryDateAsc(Set.of(account),page);verify(vendors).findByOrganisationIdInAndActiveTrueOrderByNameAsc(Set.of(account),page);
        verify(consigners).findByOrganisationIdInAndActiveTrueOrderByNameAsc(Set.of(account),page);verify(tyres).findByOrganisationIdInOrderByCreatedAtDesc(Set.of(account),page);verify(locks).findByOrganisationIdInOrderByCreatedAtDesc(Set.of(account),page);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.listExpenses(page,List.of(foreign)));
        verify(expenses,never()).findAll(any(Pageable.class));
    }
    @Test void foreignTenantCannotDeleteVendorOrExpense(){var org=new OrganisationEntity();org.setId(UUID.randomUUID());var vendor=new Vendor();vendor.setOrganisation(org);when(vendors.findById(id)).thenReturn(Optional.of(vendor));assertThrows(NotFoundException.class,()->service.deleteVendor(id));verify(vendors,never()).delete(any(Vendor.class));var expense=new Expense();expense.setOrganisation(org);when(expenses.findById(id)).thenReturn(Optional.of(expense));assertThrows(NotFoundException.class,()->service.deleteExpense(id));verify(expenses,never()).delete(any(Expense.class));}
    @Test void foreignPersonalDocumentCannotBeDeleted(){var record=new Document();var other=new UserEntity();other.setId(UUID.randomUUID());record.setCreatedBy(other);when(documents.findById(id)).thenReturn(Optional.of(record));assertThrows(NotFoundException.class,()->service.deleteDocument(id));verify(documents,never()).delete(any(Document.class));}
    @Test void viewersCannotCreateOrDeleteRecords(){login("VIEWER");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.createVendor(new FleetService.VendorRequest("Garage","MAINTENANCE",null,null,null,null)));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deleteTyre(id));verifyNoInteractions(vendors,tyres);}
    @Test void foreignLinkedDeviceIsRejectedBeforeSaving(){when(devices.findByIdAndOwnerOrOrganisation(eq(id),eq(userId),any())).thenReturn(Optional.empty());assertThrows(NotFoundException.class,()->service.createExpense(new FleetService.ExpenseRequest(id,"SMK 589 LA","FUEL",java.math.BigDecimal.TEN,"NGN",null,null)));verify(expenses,never()).save(any());}
    @Test void lockStatusChecksOwnership(){var record=new ElockDevice();var org=new OrganisationEntity();org.setId(UUID.randomUUID());record.setOrganisation(org);when(locks.findById(id)).thenReturn(Optional.of(record));assertThrows(NotFoundException.class,()->service.patchElockStatus(id,"LOCKED"));verify(locks,never()).save(any());}
    @Test void vendorEditsRequireOwnershipAndPreserveIdentity(){var record=new Vendor();record.setCreatedBy(user);when(vendors.findById(id)).thenReturn(Optional.of(record));when(vendors.save(record)).thenReturn(record);assertSame(record,service.updateVendor(id,new FleetService.VendorRequest("Ikeja garage","MAINTENANCE","Uche","08000000000","qa@example.test","Lagos")));assertEquals("Ikeja garage",record.getName());var other=new UserEntity();other.setId(UUID.randomUUID());record.setCreatedBy(other);assertThrows(NotFoundException.class,()->service.updateVendor(id,new FleetService.VendorRequest("Changed","OTHER",null,null,null,null)));assertEquals("Ikeja garage",record.getName());}
}
