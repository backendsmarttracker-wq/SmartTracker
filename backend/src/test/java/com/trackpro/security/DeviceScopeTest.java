package com.trackpro.security;

import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.OrganisationRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceScopeTest {
    @Test void evenGlobalDeviceWritesRequireActiveAncestry(){
        UUID actor=UUID.randomUUID(),child=UUID.randomUUID();
        var resolver=mock(AccountScopeResolver.class);var accounts=mock(OrganisationRepository.class);var tree=mock(AccountTree.class);
        when(resolver.resolve(PlatformCapability.DEVICE_MANAGE)).thenReturn(new AccountScopeResolver.Scope(actor,null,true,false,Set.of()));
        when(accounts.existsById(child)).thenReturn(true);var account=new OrganisationEntity();account.setId(child);account.setStatus("Active");when(accounts.findById(child)).thenReturn(Optional.of(account));
        var scope=new DeviceScope(resolver,accounts,tree);
        assertThrows(AccessDeniedException.class,()->scope.resolve(List.of(child),PlatformCapability.DEVICE_MANAGE));
        when(tree.active(child)).thenReturn(true);
        assertEquals(Set.of(child),scope.resolve(List.of(child),PlatformCapability.DEVICE_MANAGE).accounts());
    }
    @Test void trialAccountsAreWritableAndSuspendedAccountsAreNot(){
        UUID actor=UUID.randomUUID(),trial=UUID.randomUUID(),suspended=UUID.randomUUID();
        var resolver=mock(AccountScopeResolver.class);var accounts=mock(OrganisationRepository.class);var tree=mock(AccountTree.class);
        when(resolver.resolve(PlatformCapability.DEVICE_MANAGE)).thenReturn(new AccountScopeResolver.Scope(actor,null,true,false,Set.of()));
        for(var entry:Map.of(trial,"Trial",suspended,"Suspended").entrySet()){var account=new OrganisationEntity();account.setId(entry.getKey());account.setStatus(entry.getValue());when(accounts.existsById(entry.getKey())).thenReturn(true);when(accounts.findById(entry.getKey())).thenReturn(Optional.of(account));when(tree.active(entry.getKey())).thenReturn(true);}
        var scope=new DeviceScope(resolver,accounts,tree);
        assertEquals(Set.of(trial),scope.resolve(List.of(trial),PlatformCapability.DEVICE_MANAGE).accounts());
        assertThrows(AccessDeniedException.class,()->scope.resolve(List.of(suspended),PlatformCapability.DEVICE_MANAGE));
    }
    @Test void operationalStatusIsActiveOrTrialOnly(){
        for(String value:List.of("Active","active"," TRIAL ","Trial"))assertTrue(AccountStatus.operational(value),value);
        for(String value:Arrays.asList("Suspended","Churned","","pending",null))assertFalse(AccountStatus.operational(value),String.valueOf(value));
    }
}
