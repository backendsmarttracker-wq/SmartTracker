package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.WorkspaceAccessService;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceRoleDefaultsTest {
    WorkspaceAccessService.Snapshot scope(RoleName role,boolean organisation){
        var users=mock(UserRepository.class);var user=new UserEntity();user.setId(UUID.randomUUID());
        if(role!=null){var membership=new RoleEntity();membership.setName(role);user.getRoles().add(membership);}
        if(organisation){var org=new OrganisationEntity();org.setId(UUID.randomUUID());user.setOrganisation(org);}
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        var tree=mock(AccountTree.class);when(tree.active(any())).thenReturn(true);
        return new WorkspaceAccessService(users,mock(FleetRecordRepository.class),new ObjectMapper(),tree).snapshot(user.getId()).orElseThrow();
    }
    @Test void noBaseRoleAndUnconfiguredPlatformRoleCannotReadFleetModules(){for(RoleName role:Arrays.asList(null,RoleName.PLATFORM_ADMIN)){var scope=scope(role,true);assertFalse(scope.permits("/api/v1/devices","GET"));assertFalse(scope.permits("/api/v1/realtime/ticket","POST"));assertTrue(scope.permits("/api/v1/users/me","GET"));}}
    @Test void tenantWritesRequireAnExplicitAccount(){assertFalse(scope(RoleName.ADMIN,false).permits("/api/v1/devices","POST"));assertTrue(scope(RoleName.TENANT_ADMIN,true).permits("/api/v1/devices","POST"));}
    @Test void ownerRetainsExplicitPlatformAuthority(){assertTrue(scope(RoleName.SUPER_ADMIN,false).permits("/api/v1/admin/users","POST"));}
}
