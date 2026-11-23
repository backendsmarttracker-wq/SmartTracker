package com.trackpro.service;
import com.trackpro.exception.BadRequestException;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class FleetCapacityTest {
    JdbcTemplate jdbc;FleetCapacity capacity;TransactionTemplate tx;
    @BeforeEach void setup(){var ds=new DriverManagerDataSource("jdbc:h2:mem:capacity_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));capacity=new FleetCapacity(new NamedParameterJdbcTemplate(jdbc));jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,parent_id UUID,status VARCHAR(30),vehicle_limit INT,trial_expires_at TIMESTAMP WITH TIME ZONE)");jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,device_type VARCHAR(40),gateway_device_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");}
    UUID account(UUID parent,int limit){var id=UUID.randomUUID();jdbc.update("INSERT INTO organisations(id,parent_id,status,vehicle_limit) VALUES(?,?,'Active',?)",id,parent,limit);return id;}
    UUID device(UUID account,String kind,UUID gateway){var id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,device_type,gateway_device_id) VALUES(?,?,?,?)",id,account,kind,gateway);return id;}
    void check(UUID id,UUID account,String kind,UUID gateway,int quantity){tx.executeWithoutResult(status->capacity.check(id,account,kind,gateway,quantity));}
    @Test void parentCeilingsApplyAcrossChildAccountsAndWholeBatches(){var parent=account(null,2);var child=account(parent,10);device(parent,"GPS",null);check(null,child,"GPS",null,1);assertThrows(BadRequestException.class,()->check(null,child,"GPS",null,2));device(child,"GPS",null);assertThrows(BadRequestException.class,()->check(null,child,"GPS",null,1));}
    @Test void attachedAccessoriesDoNotConsumeAnotherVehicleSlotButStandaloneCamerasDo(){var account=account(null,1);var vehicle=device(account,"GPS",null);check(null,account,"Fuel Sensor",vehicle,100);check(null,account,"Dashcam",vehicle,1);assertThrows(BadRequestException.class,()->check(null,account,"Dashcam",null,1));}
    @Test void withinTreeTransfersDoNotDoubleCountAndDetachmentCannotBypassLimit(){var parent=account(null,1);var a=account(parent,1);var b=account(parent,1);var vehicle=device(a,"GPS",null);check(vehicle,b,"GPS",null,1);var camera=device(a,"Dashcam",vehicle);assertThrows(BadRequestException.class,()->check(camera,a,"Dashcam",null,1));}
    @Test void existingOverageIsRetainedWithoutAllowingGrowthOrInactiveDestinations(){var account=account(null,1);var vehicle=device(account,"GPS",null);device(account,"GPS",null);check(vehicle,account,"GPS",null,1);assertThrows(BadRequestException.class,()->check(null,account,"GPS",null,1));jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",account);assertThrows(BadRequestException.class,()->check(null,account,"Fuel Sensor",vehicle,1));}
    @Test void trialAccountsAndChildrenOfTrialRegisterWithinTheirLimitsButSuspendedStaysBlocked(){
        var trial=account(null,2);jdbc.update("UPDATE organisations SET status='Trial' WHERE id=?",trial);var child=account(trial,5);
        check(null,trial,"GPS",null,1);device(trial,"GPS",null);
        check(null,child,"GPS",null,1);device(child,"GPS",null);
        // Trial still consumes finite capacity: the Trial parent's ceiling of two applies to its whole branch.
        assertThrows(BadRequestException.class,()->check(null,child,"GPS",null,1));
        assertThrows(BadRequestException.class,()->check(null,trial,"GPS",null,1));
        var suspended=account(null,5);jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",suspended);
        assertThrows(BadRequestException.class,()->check(null,suspended,"GPS",null,1));
        var underSuspended=account(suspended,5);assertThrows(BadRequestException.class,()->check(null,underSuspended,"GPS",null,1));
        jdbc.update("UPDATE organisations SET status='Churned' WHERE id=?",suspended);assertThrows(BadRequestException.class,()->check(null,underSuspended,"GPS",null,1));
    }
    @Test void concurrentClaimsForTheLastVehicleSlotCannotBothCommit()throws Exception{
        var account=account(null,1);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try{Callable<Boolean> claim=()->{start.await();try{tx.executeWithoutResult(status->{capacity.check(null,account,"GPS",null,1);device(account,"GPS",null);});return true;}catch(BadRequestException full){return false;}};var first=pool.submit(claim);var second=pool.submit(claim);start.countDown();assertNotEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM devices",Integer.class));}finally{pool.shutdownNow();}
    }
}
