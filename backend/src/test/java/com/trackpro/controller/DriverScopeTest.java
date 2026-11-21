package com.trackpro.controller;

import com.trackpro.model.*;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DriverScopeTest {
    final UserRepository users=mock(UserRepository.class);final com.trackpro.security.DeviceScope scopes=mock(com.trackpro.security.DeviceScope.class);final DriverController controller=new DriverController(users,scopes);final UUID id=UUID.randomUUID();final UserEntity user=new UserEntity();
    @BeforeEach void prepare(){user.setId(id);when(users.findById(id)).thenReturn(Optional.of(user));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String role){var principal=new TrackProUserPrincipal(id,"qa@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @Test void unassignedOrdinaryUserCannotListAllDrivers(){login("ADMIN");when(scopes.resolve((List<UUID>)null)).thenReturn(new com.trackpro.security.DeviceScope.Selection(id,false,true,Set.of()));assertTrue(controller.list(Pageable.unpaged(),null,"").isEmpty());verify(users,never()).driverDirectory(any(),anyBoolean(),any(),anyString(),any());}
    @Test void tenantScopeSearchAndRootSelectionAreExplicit(){
        var org=new OrganisationEntity();org.setId(UUID.randomUUID());org.setName("Tenant A");var driver=new UserEntity();driver.setId(UUID.randomUUID());driver.setOrganisation(org);
        when(scopes.resolve(List.of(org.getId()))).thenReturn(new com.trackpro.security.DeviceScope.Selection(id,false,false,Set.of(org.getId())));
        when(users.driverDirectory(RoleName.DRIVER,false,Set.of(org.getId()),"%ali%",Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(driver)));
        assertEquals(org.getId(),controller.list(Pageable.unpaged(),List.of(org.getId()),"Ali").getContent().get(0).organisationId());
        when(scopes.resolve((List<UUID>)null)).thenReturn(new com.trackpro.security.DeviceScope.Selection(id,true,false,Set.of()));
        when(users.driverDirectory(eq(RoleName.DRIVER),eq(true),any(),eq("%%"),eq(Pageable.unpaged()))).thenReturn(new PageImpl<>(List.of(driver)));
        assertEquals(1,controller.list(Pageable.unpaged(),null,"").getTotalElements());
    }
}
