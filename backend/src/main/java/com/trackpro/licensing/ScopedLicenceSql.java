package com.trackpro.licensing;

import java.util.Arrays;
import java.util.stream.Collectors;

/** Aggregate entitlement policy over the caller's already-authorised scoped CTE. */
public final class ScopedLicenceSql {
    private ScopedLicenceSql(){}
    public static final String CTES="""
      , licence_ancestry(device_id,account_id,parent_id,status,trial_expires_at,depth) AS (
        SELECT d.id,o.id,o.parent_id,o.status,o.trial_expires_at,0 FROM scoped d JOIN organisations o ON o.id=d.organisation_id
        UNION ALL
        SELECT a.device_id,o.id,o.parent_id,o.status,o.trial_expires_at,a.depth+1 FROM licence_ancestry a
          JOIN organisations o ON o.id=a.parent_id WHERE a.depth<32
      ), licence_blocked(device_id) AS (
        -- Devices with a non-operational, missing or too-deep ancestor. Built once as a set: a correlated NOT EXISTS over
        -- the ancestry CTE ran as a per-device anti-join (measured ~650 ms for 500 vehicles on PostgreSQL).
        SELECT DISTINCT a.device_id FROM licence_ancestry a LEFT JOIN organisations ancestor ON ancestor.id=a.parent_id
        WHERE lower(a.status) NOT IN ('active','trial') OR a.status IS NULL OR a.trial_expires_at<=:licenceNow OR (a.parent_id IS NOT NULL AND (a.depth=32 OR ancestor.id IS NULL))
      ), entitlements(id,plan) AS (
        -- A device is licensed by its own slot or its gateway's; equi-joins keep this hashable (an OR join compared every pair).
        SELECT DISTINCT d.id,p.plan FROM scoped d
        JOIN (SELECT id AS owner_id,id AS slot_device FROM scoped UNION ALL SELECT id,gateway_device_id FROM scoped WHERE gateway_device_id IS NOT NULL) slot_owner ON slot_owner.owner_id=d.id
        JOIN licence_slots s ON s.device_id=slot_owner.slot_device
        JOIN licence_packs p ON p.id=s.pack_id JOIN organisations o ON o.id=p.organisation_id AND lower(o.status) IN ('active','trial')
        WHERE p.organisation_id=d.organisation_id AND p.revoked=false AND ACCESS_UNTIL>:licenceNow
          AND d.id NOT IN (SELECT device_id FROM licence_blocked)
      )
      """.replace("ACCESS_UNTIL",LicenceExpirySql.ACCESS_UNTIL);
    public static String permits(String alias,String module){
        if(!alias.matches("[a-z]+"))throw new IllegalArgumentException("Internal SQL alias required");
        var plans=Arrays.stream(LicencePlan.values()).filter(plan->plan.supports(module)).map(plan->"'"+plan.name()+"'").collect(Collectors.joining(","));
        if(plans.isEmpty())return "false";
        return "EXISTS(SELECT 1 FROM entitlements entitlement WHERE entitlement.id="+alias+".id AND entitlement.plan IN ("+plans+"))";
    }
}
