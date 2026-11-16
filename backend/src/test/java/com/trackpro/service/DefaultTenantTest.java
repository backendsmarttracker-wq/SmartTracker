package com.trackpro.service;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.exception.BadRequestException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DefaultTenantTest {
    final OrganisationRepository organisations=mock(OrganisationRepository.class);
    final DefaultTenant service=new DefaultTenant(organisations);
    @Test void reservedFleetAccountIsCreatedWithoutCreatingAnIdentity(){
        service.ensure();var captor=org.mockito.ArgumentCaptor.forClass(OrganisationEntity.class);
        verify(organisations).saveAndFlush(captor.capture());var account=captor.getValue();
        assertEquals(DefaultTenant.ID,account.getId());assertEquals("SmartTracker",account.getName());assertTrue(account.isPlatformDefault());
        assertNull(account.getParentId());assertEquals("Basic + AI",account.getPlan());
    }
    @Test void existingDefaultIsNotRecreatedAndSlugCollisionIsNotAdopted(){
        when(organisations.existsById(DefaultTenant.ID)).thenReturn(true);service.ensure();verify(organisations,never()).saveAndFlush(any());
        when(organisations.existsById(DefaultTenant.ID)).thenReturn(false);when(organisations.existsBySlug("smarttracker")).thenReturn(true);
        assertThrows(IllegalStateException.class,service::ensure);verify(organisations,never()).saveAndFlush(any());
    }
    @Test void tenantOwnerKeepsOwnFleetAndRootWithoutTenantDefaultsToPlatformFleet(){
        var platform=new OrganisationEntity();platform.setId(DefaultTenant.ID);when(organisations.findById(DefaultTenant.ID)).thenReturn(Optional.of(platform));
        var user=new UserEntity();assertSame(platform,service.forOwner(user));var customer=new OrganisationEntity();customer.setId(UUID.randomUUID());
        user.setOrganisation(customer);assertSame(customer,service.forOwner(user));
    }
    @Test void defaultFleetCannotBeDeletedOrSuspended(){
        var account=new OrganisationEntity();account.setId(DefaultTenant.ID);account.setPlatformDefault(true);
        when(organisations.findById(DefaultTenant.ID)).thenReturn(Optional.of(account));var admin=new AdminOrganisationService(organisations,mock(AccountDirectoryService.class));
        assertThrows(BadRequestException.class,()->admin.delete(DefaultTenant.ID));
        assertThrows(BadRequestException.class,()->admin.setStatus(DefaultTenant.ID,"Suspended"));verify(organisations,never()).delete(any());
    }
}
