package com.trackpro.demo;

import com.trackpro.security.TrackProUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Demo accounts are view-only: every POST, PUT, PATCH and DELETE from a demo user is refused, whatever the
 * user's role. Only session upkeep and requests that read through POST (realtime ticket, assistant chat) pass.
 */
@Configuration
public class DemoReadOnlyInterceptor implements HandlerInterceptor,WebMvcConfigurer {
    static final String MESSAGE="Demo accounts are view-only. Write, delete, and admin actions are disabled.";
    private static final Set<String> WRITES=Set.of("POST","PUT","PATCH","DELETE");
    private static final Set<String> READ_LIKE=Set.of(
            "/api/v1/auth/login","/api/v1/auth/refresh","/api/v1/auth/logout",
            "/api/v1/realtime/ticket","/api/v1/assistant/chat","/api/fleet-ai/chat");
    private final DemoAccounts demo;
    public DemoReadOnlyInterceptor(DemoAccounts demo){this.demo=demo;}

    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/**");}

    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler)throws java.io.IOException{
        if(!WRITES.contains(request.getMethod()))return true;
        String path=request.getRequestURI().substring(request.getContextPath().length());
        if(path.endsWith("/")&&path.length()>1)path=path.substring(0,path.length()-1);
        if(READ_LIKE.contains(path))return true;
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!(authentication.getPrincipal() instanceof TrackProUserPrincipal principal))return true; // security layer decides
        if(!demo.isDemoUser(principal.userId()))return true;
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.getWriter().write("{\"message\":\""+MESSAGE+"\"}");
        return false;
    }
}
