package com.trackpro.controller;

import com.trackpro.dto.auth.AuthResponse;
import com.trackpro.dto.auth.LoginRequest;
import com.trackpro.dto.auth.LogoutRequest;
import com.trackpro.dto.auth.RefreshRequest;
import com.trackpro.service.AuthService;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authService;
    private final com.trackpro.security.AuthAbuseGuard abuse;

    public AuthController(AuthService authService,com.trackpro.security.AuthAbuseGuard abuse) {
        this.authService = authService;
        this.abuse = abuse;
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req,jakarta.servlet.http.HttpServletRequest request) {
        abuse.login(req.email(),request.getRemoteAddr());
        try {
            var response=authService.login(req.email().trim(), req.password(), Instant.now());
            abuse.successfulLogin(req.email());return response;
        }catch(com.trackpro.exception.UnauthorizedException rejected){abuse.failedLogin(req.email());throw rejected;}
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshRequest req,jakarta.servlet.http.HttpServletRequest request) {
        abuse.refresh(req.refreshToken(),request.getRemoteAddr());
        return authService.refresh(req.refreshToken(), Instant.now());
    }

    @PostMapping("/logout")
    public void logout(@Valid @RequestBody LogoutRequest req) {
        authService.logout(req.refreshToken(), Instant.now());
    }
}
