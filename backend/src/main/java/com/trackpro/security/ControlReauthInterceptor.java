package com.trackpro.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Requires a password-confirmation token (X-Reauth-Token, from POST /api/v1/auth/reauth) on engine
 * immobilise/mobilise. Controlled by trackpro.security.control-reauth.required (default true); clients
 * that cannot yet perform reauth need the property disabled.
 */
@Configuration
public class ControlReauthInterceptor implements HandlerInterceptor,WebMvcConfigurer {
    public static final String HEADER="X-Reauth-Token";
    private static final Pattern PATH=Pattern.compile("^/api/v1/devices/([^/]+)/(immobilise|mobilise)/?$");
    private final ControlReauthTokens tokens;
    private final boolean required;
    public ControlReauthInterceptor(ControlReauthTokens tokens,@Value("${trackpro.security.control-reauth.required:true}") boolean required){
        this.tokens=tokens;this.required=required;
    }
    @Override public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(this).addPathPatterns("/api/v1/devices/*/immobilise","/api/v1/devices/*/mobilise");
    }
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler)throws java.io.IOException{
        if(!required||!"POST".equals(request.getMethod()))return true;
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!(authentication.getPrincipal() instanceof TrackProUserPrincipal principal))return true; // security layer rejects
        var match=PATH.matcher(request.getRequestURI());
        if(!match.matches())return true;
        UUID device;
        try{device=UUID.fromString(match.group(1));}catch(IllegalArgumentException invalid){return true;} // controller rejects the malformed id
        String action=match.group(2).toUpperCase(Locale.ROOT);
        if(tokens.consume(request.getHeader(HEADER),principal.userId(),device,action,request.getHeader("Idempotency-Key")))return true;
        response.setStatus(403);response.setContentType("application/json");
        response.getWriter().write("{\"message\":\"Password confirmation required\"}");
        return false;
    }
}
