package com.trackpro.security;

import com.trackpro.model.RoleName;
import com.trackpro.model.UserEntity;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Super-administrator tiers.
 *
 * <p>{@code SUPER_ADMIN} is the protected root owner: it cannot be disabled, deleted or re-roled through
 * account administration. {@code PLATFORM_SUPER_ADMIN} holds the same platform authority but is not
 * protected. Its sessions carry the effective {@code SUPER_ADMIN} authority so every existing root check
 * applies to it, while account-management guards use the stored role to keep it away from protected
 * accounts. Platform super administrators may create other platform super administrators; only the
 * protected root may disable or delete one.
 */
public final class PlatformRoles {
    public static final String ROOT = RoleName.SUPER_ADMIN.name();
    public static final String PLATFORM_SUPER = RoleName.PLATFORM_SUPER_ADMIN.name();

    private PlatformRoles() {
    }

    /** Stored role names plus the authority they imply; sorted and duplicate-free. */
    public static List<String> effective(Collection<String> stored) {
        var roles = new ArrayList<>(stored);
        if (roles.contains(PLATFORM_SUPER) && !roles.contains(ROOT)) roles.add(ROOT);
        return roles.stream().distinct().sorted().toList();
    }

    public static List<String> effective(UserEntity user) {
        return effective(user.getRoles().stream().map(role -> role.getName().name()).toList());
    }

    /** True for the protected root owner only. */
    public static boolean isProtected(UserEntity user) {
        return user.getRoles().stream().anyMatch(role -> role.getName() == RoleName.SUPER_ADMIN);
    }

    public static boolean isPlatformSuper(UserEntity user) {
        return user.getRoles().stream().anyMatch(role -> role.getName() == RoleName.PLATFORM_SUPER_ADMIN);
    }

    /** Either super-administrator tier: full platform authority. */
    public static boolean isSuperAdmin(UserEntity user) {
        return isProtected(user) || isPlatformSuper(user);
    }

    /** True when the effective session roles belong to the protected root rather than a platform super administrator. */
    public static boolean isProtectedSession(Collection<String> effectiveRoles) {
        return effectiveRoles.contains(ROOT) && !effectiveRoles.contains(PLATFORM_SUPER);
    }
}
