package com.trackpro.security;

import java.util.Locale;
import java.util.Set;

/**
 * Single definition of an operational account. Trial accounts operate exactly like Active ones
 * (they still need finite issued seats and configured vehicle limits); Suspended, Churned and
 * unknown values never do.
 */
public final class AccountStatus {
    private AccountStatus(){}
    private static final Set<String> OPERATIONAL=Set.of("active","trial");
    /** SQL list literal for {@code lower(status) IN ...} predicates. Must match {@link #operational(String)}. */
    public static final String OPERATIONAL_SQL="('active','trial')";
    public static boolean operational(String status){
        return status!=null&&OPERATIONAL.contains(status.trim().toLowerCase(Locale.ROOT));
    }
}
