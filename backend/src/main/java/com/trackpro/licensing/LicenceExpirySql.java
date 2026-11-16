package com.trackpro.licensing;

/** UTC instants define exact cutoffs; the account policy adds whole 24-hour grace days (86,400 s, never a calendar day that a session zone could stretch across daylight saving). */
public final class LicenceExpirySql {
    private LicenceExpirySql(){}
    public static final String ACCESS_UNTIL="(s.expires_at+(COALESCE((SELECT policy.grace_days FROM licence_policies policy WHERE policy.organisation_id=p.organisation_id),0)*86400*INTERVAL '1' SECOND))";
}
