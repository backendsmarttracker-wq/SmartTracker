package com.trackpro;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Conserved inventory for registration tests; production registration must consume a seat. */
final class RegistrationLicenceFixture {
    static UUID issue(JdbcTemplate jdbc, UUID account, int quantity) {
        UUID pack = UUID.randomUUID();
        jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,created_by,revoked,created_at) SELECT ?,?,'ADVANCED_AI',2592000,id,false,CURRENT_TIMESTAMP FROM users ORDER BY id LIMIT 1", pack, account);
        for (int i=0; i<quantity; i++) jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,remaining_seconds) VALUES(?,?,?,2592000)",UUID.randomUUID(),pack,pack);
        return pack;
    }
}
