package com.trackpro.security;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import static org.mockito.Mockito.*;

class ActionAuditInterceptorTest {
    static class Handler {public void change(){}}
    final AuditTrail audit=mock(AuditTrail.class);final UUID actor=UUID.randomUUID(),subject=UUID.randomUUID();
    HandlerMethod handler()throws Exception{return new HandlerMethod(new Handler(),Handler.class.getMethod("change"));}
    void authenticated(){var principal=new TrackProUserPrincipal(actor,"user@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void writesBoundedMetadataForDeviceAndRemoteActions()throws Exception {
        authenticated();
        for(var kind:Map.of("/api/v1/devices/"+subject,AuditTrail.Event.DEVICE_CHANGE,"/api/v1/devices/"+subject+"/immobilise",AuditTrail.Event.REMOTE_COMMAND).entrySet()){
            var request=new MockHttpServletRequest("POST",kind.getKey());request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,Map.of("id",subject.toString()));
            request.addHeader("Authorization","not-recorded");request.setContent("not-recorded".getBytes());
            new ActionAuditInterceptor(audit).afterCompletion(request,new MockHttpServletResponse(),handler(),null);
            verify(audit).action(kind.getValue(),actor,subject,200,"Handler#change");
        }
        verifyNoMoreInteractions(audit);
    }
    @Test void adminFailuresAreRecordedWithoutExceptionDetails()throws Exception {
        authenticated();var response=new MockHttpServletResponse();response.setStatus(403);
        new ActionAuditInterceptor(audit).afterCompletion(new MockHttpServletRequest("POST","/api/v1/admin/users"),response,handler(),null);
        verify(audit).action(AuditTrail.Event.ADMIN_ACTION,actor,null,403,"Handler#change");
    }
    @Test void anonymousAndReadOnlyTrafficDoesNotBecomeMutationEvents()throws Exception {
        var interceptor=new ActionAuditInterceptor(audit);
        interceptor.afterCompletion(new MockHttpServletRequest("POST","/api/v1/devices"),new MockHttpServletResponse(),handler(),null);
        authenticated();interceptor.afterCompletion(new MockHttpServletRequest("GET","/api/v1/devices"),new MockHttpServletResponse(),handler(),null);
        verifyNoInteractions(audit);
    }
}
