package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class AccountRetentionGuardTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void cascadeAndSetNullRelationsMustBeEmptyBeforeAccountDeletion(boolean lowercase){
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:retention_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER="+lowercase,"sa",""));
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY)");
        jdbc.execute("CREATE TABLE retained_records(id UUID PRIMARY KEY,organisation_id UUID REFERENCES organisations(id) ON DELETE CASCADE)");
        jdbc.execute("CREATE TABLE other_records(id UUID PRIMARY KEY,org_id UUID REFERENCES organisations(id) ON DELETE SET NULL)");
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO organisations VALUES(?)",id);var guard=new AccountRetentionGuard(jdbc);
        assertDoesNotThrow(()->guard.requireEmpty(id));jdbc.update("INSERT INTO retained_records VALUES(?,?)",UUID.randomUUID(),id);
        assertThrows(BadRequestException.class,()->guard.requireEmpty(id));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM retained_records",Integer.class));
        UUID empty=UUID.randomUUID();jdbc.update("INSERT INTO organisations VALUES(?)",empty);assertDoesNotThrow(()->guard.requireEmpty(empty));
        jdbc.update("INSERT INTO other_records VALUES(?,?)",UUID.randomUUID(),empty);assertThrows(BadRequestException.class,()->guard.requireEmpty(empty));
    }
}
