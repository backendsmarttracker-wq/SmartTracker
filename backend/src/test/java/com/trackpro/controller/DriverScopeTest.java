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
    final UserRepository users=mock(UserRepository.class);final DriverController controller=new DriverController(users);final UUID id=UUID.randomUUID();final UserEntity user=new UserEntity();
    @BeforeEach void prepare(){user.setId(id);when(users.findById(id)).thenReturn(Optional.of(user));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String role){var principal=new TrackProUserPrincipal(id,"qa@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @Test void unassignedOrdinaryUserCannotListAllDrivers(){login("ADMIN");assertTrue(controller.list(Pageable.unpaged()).isEmpty());verify(users,never()).findByRoleName(any(),any());verify(users,never()).findByOrganisationIdAndRoleName(any(),any(),any());}
    @Test void tenantScopeAndRootAreExplicit(){login("ADMIN");var org=new OrganisationEntity();org.setId(UUID.randomUUID());org.setName("Tenant A");user.setOrganisation(org);var driver=new UserEntity();driver.setId(UUID.randomUUID());driver.setOrganisation(org);when(users.findByOrganisationIdAndRoleName(org.getId(),RoleName.DRIVER,Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(driver)));assertEquals(org.getId(),controller.list(Pageable.unpaged()).getContent().get(0).organisationId());login("SUPER_ADMIN");when(users.findByRoleName(RoleName.DRIVER,Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(driver)));assertEquals(1,controller.list(Pageable.unpaged()).getTotalElements());}
}
