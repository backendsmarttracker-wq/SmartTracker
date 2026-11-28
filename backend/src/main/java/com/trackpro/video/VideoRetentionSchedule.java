package com.trackpro.video;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A daily sweep resumes in leased batches after API restarts and across multiple workers. */
@Service
public class VideoRetentionSchedule {
    record Sweep(UUID lease,LocalDate day){}
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;
    public VideoRetentionSchedule(JdbcTemplate jdbc,PlatformTransactionManager manager){this.jdbc=jdbc;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    void request(LocalDate day,Instant now){tx.executeWithoutResult(status->{var row=jdbc.queryForMap("SELECT * FROM video_retention_sweeps WHERE id=1 FOR UPDATE");if(row.get("run_for")!=null&&!LocalDate.parse(row.get("run_for").toString()).isBefore(day))return;jdbc.update("UPDATE video_retention_sweeps SET run_for=?,started_at=?,completed_at=NULL,next_batch_at=? WHERE id=1",java.sql.Date.valueOf(day),Timestamp.from(now),Timestamp.from(now));});}
    Sweep claim(Instant now){return tx.execute(status->{var rows=jdbc.queryForList("SELECT * FROM video_retention_sweeps WHERE id=1 AND run_for IS NOT NULL AND completed_at IS NULL AND next_batch_at<=? AND (lease_until IS NULL OR lease_until<=?) FOR UPDATE",Timestamp.from(now),Timestamp.from(now));if(rows.isEmpty())return null;UUID lease=UUID.randomUUID();jdbc.update("UPDATE video_retention_sweeps SET lease_token=?,lease_until=? WHERE id=1",lease,Timestamp.from(now.plusSeconds(600)));return new Sweep(lease,LocalDate.parse(rows.get(0).get("run_for").toString()));});}
    void finish(Sweep sweep,boolean more,boolean failures,Instant now){jdbc.update("UPDATE video_retention_sweeps SET completed_at=?,next_batch_at=?,lease_token=NULL,lease_until=NULL WHERE id=1 AND lease_token=? AND run_for=?",more?null:Timestamp.from(now),Timestamp.from(now.plusSeconds(failures?300:1)),sweep.lease(),java.sql.Date.valueOf(sweep.day()));}
}
