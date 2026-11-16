package com.trackpro.alert.service;

import com.trackpro.alert.AlertType;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.RealtimeFleetAccess;
import com.trackpro.service.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AlertEmailOutboxTest {
    final DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:email_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(source);
    final DeviceAlertRepository alerts=mock(DeviceAlertRepository.class);
    final AlertNotificationSettingRepository preferences=mock(AlertNotificationSettingRepository.class);
    final WorkspaceAccessService access=mock(WorkspaceAccessService.class);
    final RealtimeFleetAccess fleet=mock(RealtimeFleetAccess.class);
    final ResendEmailClient email=mock(ResendEmailClient.class);
    final DataSourceTransactionManager manager=new DataSourceTransactionManager(source);
    final TransactionTemplate tx=new TransactionTemplate(manager);
    final AlertEmailOutbox outbox=new AlertEmailOutbox(new NamedParameterJdbcTemplate(jdbc),alerts,preferences,access,fleet,email,manager);
    final UUID alertId=UUID.randomUUID(),actor=UUID.randomUUID(),deviceId=UUID.randomUUID(),settingId=UUID.randomUUID();
    final DeviceAlert alert=new DeviceAlert();final AlertNotificationSetting setting=new AlertNotificationSetting();
    AlertEmailOutboxTest(){
        jdbc.execute("CREATE TABLE alert_email_deliveries(alert_id UUID,user_id UUID,setting_id UUID,recipient VARCHAR(320),subject VARCHAR(200),message_text TEXT,status VARCHAR(20),attempts INT,next_attempt TIMESTAMP,lease_until TIMESTAMP,lease_token UUID,provider_id VARCHAR(160),provider_state VARCHAR(20),last_error VARCHAR(160),created_at TIMESTAMP,updated_at TIMESTAMP,PRIMARY KEY(alert_id,user_id))");
        jdbc.execute("CREATE TABLE alert_email_provider_events(provider_id VARCHAR(160) PRIMARY KEY,state VARCHAR(20),precedence INT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY,email VARCHAR(320),enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE alert_notification_settings(id UUID PRIMARY KEY,user_id UUID,alert_key VARCHAR(80),email_notifications BOOLEAN,sub_user_name VARCHAR(160),vehicle_group_name VARCHAR(160))");
        jdbc.execute("CREATE TABLE alert_notification_setting_vehicles(setting_id UUID,device_id UUID)");
        jdbc.update("INSERT INTO users VALUES(?,'fixture@example.test',true)",actor);
        jdbc.update("INSERT INTO alert_notification_settings VALUES(?,?,'overspeed',true,'all','all')",settingId,actor);
        var device=new DeviceEntity();device.setId(deviceId);device.setName("Fixture truck");
        org.springframework.test.util.ReflectionTestUtils.setField(alert,"id",alertId);alert.setDevice(device);alert.setAlertType(AlertType.OVERSPEED);alert.setAlertTime(Instant.now());alert.setMessage("Fixture <message>");
        var user=new UserEntity();user.setId(actor);setting.setId(settingId);setting.setUser(user);setting.setAlertKey("overspeed");setting.setEmailNotifications(true);
        when(alerts.findById(alertId)).thenReturn(Optional.of(alert));when(preferences.findById(settingId)).thenReturn(Optional.of(setting));
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("VIEWER"),0,Map.of("control","READ"))));
        when(fleet.deviceEvent(actor,deviceId,"control",alert.getAlertTime())).thenReturn(true);
        when(email.sendAlert(anyString(),anyString(),anyString(),anyString(),anyString())).thenReturn("fixture-provider-id");
    }
    void enqueue(){tx.executeWithoutResult(status->outbox.enqueue(alert));}
    String state(){return jdbc.queryForObject("SELECT status FROM alert_email_deliveries",String.class);}
    @Test void intentRollsBackWithTheAlertAndNoProviderCallOccurs(){
        tx.executeWithoutResult(status->{outbox.enqueue(alert);status.setRollbackOnly();});
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM alert_email_deliveries",Integer.class));verifyNoInteractions(email);
    }
    @Test void repeatedEnqueueMakesOneJobAndProviderAcceptanceIsRecorded(){
        enqueue();enqueue();assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM alert_email_deliveries",Integer.class));
        assertTrue(outbox.runOne());assertEquals("ACCEPTED",state());assertFalse(outbox.runOne());
        verify(email).sendAlert(eq("fixture@example.test"),eq("Smart Tracker alert"),contains("&lt;message&gt;"),contains("Fixture <message>"),eq("alert/"+alertId+"/"+actor));
    }
    @Test void retryKeepsTheIdenticalProviderKeyAndPayload(){
        enqueue();when(email.sendAlert(anyString(),anyString(),anyString(),anyString(),anyString())).thenThrow(new IllegalStateException("fixture unavailable")).thenReturn("recovered");
        assertTrue(outbox.runOne());assertEquals("RETRY",state());assertFalse(outbox.runOne());
        jdbc.update("UPDATE alert_email_deliveries SET next_attempt=?",Timestamp.from(Instant.now().minusSeconds(1)));
        assertTrue(outbox.runOne());assertEquals("ACCEPTED",state());
        verify(email,times(2)).sendAlert(eq("fixture@example.test"),eq("Smart Tracker alert"),anyString(),anyString(),eq("alert/"+alertId+"/"+actor));
    }
    @Test void changedPreferenceOrRevokedFleetAccessSkipsBeforeProvider(){
        enqueue();when(fleet.deviceEvent(actor,deviceId,"control",alert.getAlertTime())).thenReturn(false);
        assertTrue(outbox.runOne());assertEquals("SKIPPED",state());verifyNoInteractions(email);
    }
    @Test void emailChangeCannotRedirectAnAlreadyQueuedMessage(){
        enqueue();when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"changed@example.test",List.of("VIEWER"),0,Map.of("control","READ"))));
        assertTrue(outbox.runOne());assertEquals("SKIPPED",state());verifyNoInteractions(email);
    }
    @Test void expiredLeaseIsRecoveredButAnOldAmbiguousJobIsNeverResent(){
        enqueue();jdbc.update("UPDATE alert_email_deliveries SET status='RUNNING',lease_until=?",Timestamp.from(Instant.now().minusSeconds(1)));
        assertTrue(outbox.runOne());assertEquals("ACCEPTED",state());
        jdbc.update("UPDATE alert_email_deliveries SET status='RETRY',next_attempt=?,created_at=?",Timestamp.from(Instant.now().minusSeconds(1)),Timestamp.from(Instant.now().minusSeconds(24*3600)));
        clearInvocations(email);assertTrue(outbox.runOne());assertEquals("FAILED",state());verifyNoInteractions(email);
    }
    @Test void optOutAndVehicleFiltersDoNotProduceJobs(){
        jdbc.update("INSERT INTO alert_notification_setting_vehicles VALUES(?,?)",settingId,UUID.randomUUID());enqueue();
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM alert_email_deliveries",Integer.class));
        jdbc.update("UPDATE alert_notification_settings SET email_notifications=false");enqueue();
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM alert_email_deliveries",Integer.class));
    }
    @Test void earlyCallbackSurvivesResponseRaceAndNegativeOutcomeCannotRegress(){
        enqueue();tx.executeWithoutResult(status->outbox.providerEvent("fixture-provider-id","delivered"));
        assertTrue(outbox.runOne());assertEquals("DELIVERED",jdbc.queryForObject("SELECT provider_state FROM alert_email_deliveries",String.class));
        tx.executeWithoutResult(status->outbox.providerEvent("fixture-provider-id","bounced"));
        tx.executeWithoutResult(status->outbox.providerEvent("fixture-provider-id","delivered"));
        assertEquals("BOUNCED",jdbc.queryForObject("SELECT provider_state FROM alert_email_deliveries",String.class));
    }
}
