package com.trackpro.security;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final com.trackpro.service.WorkspaceAccessService access;

    public JwtAuthenticationFilter(JwtService jwtService,com.trackpro.service.WorkspaceAccessService access) {
        this.jwtService = jwtService;
        this.access=access;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        // StreamingResponseBody resumes on an ASYNC dispatch after the request
        // thread's SecurityContext has been cleared. Re-read the bearer token so
        // streamed endpoints remain authenticated for the full response.
        return false;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring("Bearer ".length()).trim();
            if (!token.isEmpty() && SecurityContextHolder.getContext().getAuthentication() == null) {
                try {
                    var claims = jwtService.parseAndValidate(token);
                    var userId = jwtService.subjectAsUserId(claims);
                    var snapshot=access.snapshot(userId);
                    long version=claims.get("version") instanceof Number number?number.longValue():0;
                    if(snapshot.isEmpty()||snapshot.get().tokenVersion()!=version){filterChain.doFilter(request,response);return;}
                    if(!snapshot.get().permits(request.getRequestURI(),request.getMethod())){response.setStatus(403);response.setContentType("application/json");response.getWriter().write("{\"message\":\"Your account does not have access to this module or action\"}");return;}
                    List<String> roles = snapshot.get().roles();
                    String email = snapshot.get().email();
                    var principal = new TrackProUserPrincipal(userId, email, "", true, roles);
                    var auth = new UsernamePasswordAuthenticationToken(principal, token, principal.getAuthorities());
                    SecurityContextHolder.getContext().setAuthentication(auth);
                } catch (JwtException | IllegalArgumentException ignored) {
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
