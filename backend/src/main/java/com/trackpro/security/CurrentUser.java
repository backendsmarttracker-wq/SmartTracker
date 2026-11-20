package com.trackpro.security;

import com.trackpro.exception.UnauthorizedException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class CurrentUser {
    private CurrentUser() {
    }

    public static TrackProUserPrincipal principal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof TrackProUserPrincipal principal)) {
            throw new UnauthorizedException("Authentication required");
        }
        return principal;
    }

    public static UUID userId() {
        return principal().userId();
    }

    /** Either super-administrator tier (platform super administrators carry the effective SUPER_ADMIN role). */
    public static boolean isRoot() {
        return principal().roles().contains("SUPER_ADMIN");
    }

    /** The protected root owner only; platform super administrators are excluded. */
    public static boolean isProtectedRoot() {
        return PlatformRoles.isProtectedSession(principal().roles());
    }
}
