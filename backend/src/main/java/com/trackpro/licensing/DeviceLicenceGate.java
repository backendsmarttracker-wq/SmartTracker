package com.trackpro.licensing;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/** Device entitlement is checked after object access; root fleet devices consume seats too. */
@Service
public class DeviceLicenceGate {
    private final NamedParameterJdbcTemplate jdbc;
    public DeviceLicenceGate(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    public boolean permits(UUID device,String module){
        return permitted(List.of(device),module).contains(device);
    }
    /** Bounded batch policy for map, report and sensor queries; it never grants object access. */
    public Set<UUID> permitted(Collection<UUID> devices,String module){
        if(devices==null||devices.size()>200||devices.stream().anyMatch(Objects::isNull))throw new com.trackpro.exception.BadRequestException("Check at most 200 device licences at a time");
        if(devices.isEmpty())return Set.of();
        var plans=Arrays.stream(LicencePlan.values()).filter(plan->plan.supports(module)).map(Enum::name).toList();
        if(plans.isEmpty())return Set.of();
        var allowed=jdbc.queryForList("""
          WITH RECURSIVE ancestry(device_id,account_id,parent_id,status,depth) AS (
            SELECT d.id,o.id,o.parent_id,o.status,0 FROM devices d JOIN organisations o ON o.id=d.organisation_id WHERE d.id IN (:ids)
            UNION ALL
            SELECT a.device_id,o.id,o.parent_id,o.status,a.depth+1 FROM ancestry a JOIN organisations o ON o.id=a.parent_id WHERE a.depth<32
          ), blocked(device_id) AS (
            -- Built once as a set; a correlated NOT EXISTS over the ancestry CTE runs as a per-device anti-join.
            SELECT DISTINCT a.device_id FROM ancestry a LEFT JOIN organisations ancestor ON ancestor.id=a.parent_id
            WHERE lower(a.status) NOT IN OPERATIONAL_STATUSES OR a.status IS NULL OR (a.parent_id IS NOT NULL AND (a.depth=32 OR ancestor.id IS NULL))
          )
          SELECT DISTINCT d.id FROM devices d
          JOIN (SELECT id AS owner_id,id AS slot_device FROM devices WHERE id IN (:ids) UNION ALL SELECT id,gateway_device_id FROM devices WHERE id IN (:ids) AND gateway_device_id IS NOT NULL) slot_owner ON slot_owner.owner_id=d.id
          JOIN licence_slots s ON s.device_id=slot_owner.slot_device
          JOIN licence_packs p ON p.id=s.pack_id JOIN organisations o ON o.id=p.organisation_id AND lower(o.status) IN OPERATIONAL_STATUSES
          WHERE d.id IN (:ids) AND p.organisation_id=d.organisation_id
            AND p.revoked=false AND ACCESS_UNTIL>:now AND p.plan IN (:plans)
            AND d.id NOT IN (SELECT device_id FROM blocked)
          """.replace("ACCESS_UNTIL",LicenceExpirySql.ACCESS_UNTIL).replace("OPERATIONAL_STATUSES",com.trackpro.security.AccountStatus.OPERATIONAL_SQL),Map.of("ids",devices,"now",LicenceTime.bind(Instant.now()),"plans",plans),UUID.class);
        return Set.copyOf(allowed);
    }
    public void require(UUID device,String module){if(!permits(device,module))throw new AccessDeniedException("This device needs an active licence with "+module+" access");}
}
