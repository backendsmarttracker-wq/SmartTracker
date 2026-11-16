package com.trackpro.security;

import com.trackpro.config.TrackProSecurityProperties;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.UserRepository;
import com.trackpro.service.WorkspaceAccessService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceAuthenticationFilterTest {
    static String freshKey(){byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);return java.util.Base64.getEncoder().encodeToString(key);}
    final JwtService jwt=new JwtService(new TrackProSecurityProperties("test",freshKey(),Duration.ofMinutes(15),Duration.ofDays(7)));
    final WorkspaceAccessService access=mock(WorkspaceAccessService.class);final UUID id=UUID.randomUUID();
    String token(){return jwt.createAccessToken(new TrackProUserPrincipal(id,"user@example.test","",true,List.of("SUPER_ADMIN")),Instant.now());}
    MockHttpServletRequest request(String path){var request=new MockHttpServletRequest("GET",path);request.addHeader("Authorization","Bearer "+token());return request;}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void readOnlyTrackingUserCanRequestTicketButDisabledTrackingCannot() throws Exception {
        for(String permission:List.of("READ","NONE")){
            SecurityContextHolder.clearContext();
            when(access.snapshot(id)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(id,"user@example.test",List.of("VIEWER"),0,Map.of("control",permission))));
            var request=request("/api/v1/realtime/ticket");request.setMethod("POST");
            var response=new MockHttpServletResponse();var dispatched=new java.util.concurrent.atomic.AtomicBoolean();
            new JwtAuthenticationFilter(jwt,access).doFilter(request,response,(req,res)->{dispatched.set(true);assertNotNull(SecurityContextHolder.getContext().getAuthentication());});
            assertEquals(permission.equals("READ"),dispatched.get());
            if(permission.equals("NONE"))assertEquals(403,response.getStatus());
        }
    }
    @Test void currentDatabaseRolesReplaceStaleTokenRoles() throws Exception {when(access.snapshot(id)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(id,"user@example.test",List.of("VIEWER"),0,Map.of("control","READ"))));new JwtAuthenticationFilter(jwt,access).doFilter(request("/api/v1/devices"),new MockHttpServletResponse(),(req,res)->{assertEquals(List.of("VIEWER"),CurrentUser.principal().roles());assertFalse(CurrentUser.principal().getAuthorities().stream().anyMatch(role->role.getAuthority().equals("ROLE_SUPER_ADMIN")));});}
    @Test void revokedTokenCannotCreateAnAuthentication() throws Exception {when(access.snapshot(id)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(id,"user@example.test",List.of("ADMIN"),1,Map.of("control","WRITE"))));new JwtAuthenticationFilter(jwt,access).doFilter(request("/api/v1/devices"),new MockHttpServletResponse(),(req,res)->assertNull(SecurityContextHolder.getContext().getAuthentication()));}
    @Test void deniedModuleIsRejectedBeforeControllerDispatch() throws Exception {when(access.snapshot(id)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(id,"user@example.test",List.of("ADMIN"),0,Map.of("fuel","NONE"))));var response=new MockHttpServletResponse();new JwtAuthenticationFilter(jwt,access).doFilter(request("/api/v1/reports/fuel-consumption"),response,(req,res)->fail("Denied module reached the controller"));assertEquals(403,response.getStatus());}
    @Test void issuedTokensIncludeCurrentSessionVersion(){var users=mock(UserRepository.class);var user=new UserEntity();user.setTokenVersion(7);when(users.findById(id)).thenReturn(Optional.of(user));ReflectionTestUtils.setField(jwt,"users",users);assertEquals(7,((Number)jwt.parseAndValidate(token()).get("version")).intValue());}
    @Test void realtimeTicketsAndApiTokensCannotBeInterchanged(){String ticket=jwt.createSocketTicket(id,3,Instant.now());assertEquals(id,jwt.subjectAsUserId(jwt.parseSocketTicket(ticket)));assertThrows(io.jsonwebtoken.JwtException.class,()->jwt.parseAndValidate(ticket));assertThrows(io.jsonwebtoken.JwtException.class,()->jwt.parseSocketTicket(token()));assertThrows(io.jsonwebtoken.JwtException.class,()->jwt.parseSocketTicket(jwt.createSocketTicket(id,3,Instant.now().minusSeconds(120))));}
}
