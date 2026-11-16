package com.trackpro.security;

import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class ActionAuditInterceptor implements HandlerInterceptor,WebMvcConfigurer {
    private final AuditTrail audit;
    public ActionAuditInterceptor(AuditTrail audit){this.audit=audit;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/**");}
    @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception failure){
        if(List.of("GET","HEAD","OPTIONS").contains(request.getMethod()))return;
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!(authentication.getPrincipal() instanceof TrackProUserPrincipal principal))return;
        if(!(handler instanceof org.springframework.web.method.HandlerMethod method))return;
        String path=request.getRequestURI();AuditTrail.Event event;
        if(path.startsWith("/api/v1/admin/"))event=AuditTrail.Event.ADMIN_ACTION;
        else if(path.contains("/commands")||path.startsWith("/api/v1/sms/devices/")||path.contains("/remote-control")||path.endsWith("/immobilise")||path.endsWith("/mobilise"))event=AuditTrail.Event.REMOTE_COMMAND;
        else if(path.equals("/api/v1/devices")||path.startsWith("/api/v1/devices/"))event=AuditTrail.Event.DEVICE_CHANGE;
        else return;
        UUID subject=null;
        var variables=request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if(variables instanceof Map<?,?> values)for(String key:List.of("deviceId","userId","id")){
            Object value=values.get(key);if(value instanceof String text)try{subject=UUID.fromString(text);break;}catch(IllegalArgumentException ignored){}
        }
        audit.action(event,principal.userId(),subject,failure==null?response.getStatus():500,method.getBeanType().getSimpleName()+"#"+method.getMethod().getName());
    }
}
