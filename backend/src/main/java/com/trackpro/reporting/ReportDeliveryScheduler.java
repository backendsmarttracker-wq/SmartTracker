package com.trackpro.reporting;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReportDeliveryScheduler {
    private static final Logger log=LoggerFactory.getLogger(ReportDeliveryScheduler.class);
    private final ReportScheduleRepository schedules;private final ReportDeliveryRunRepository runs;private final ReportScheduleService service;private final ReportDeliveryWorker worker;private final boolean enabled;
    public ReportDeliveryScheduler(ReportScheduleRepository schedules,ReportDeliveryRunRepository runs,ReportScheduleService service,ReportDeliveryWorker worker,@Value("${trackpro.reports.scheduling.enabled:true}") boolean enabled){this.schedules=schedules;this.runs=runs;this.service=service;this.worker=worker;this.enabled=enabled;}
    @Scheduled(initialDelayString="${trackpro.reports.scheduling.initial-delay-ms:15000}",fixedDelayString="${trackpro.reports.scheduling.poll-ms:15000}")
    public void tick(){if(!enabled)return;var now=Instant.now();for(var schedule:schedules.findByDeletedAtIsNullAndActiveTrueAndNextRunAtLessThanEqualOrderByNextRunAtAsc(now,PageRequest.of(0,20))){try{service.queueDue(schedule.id,now);}catch(Exception failure){log.warn("Report schedule queue failed schedule={} type={}",schedule.id,failure.getClass().getSimpleName());}}for(var id:runs.pending(now.minusSeconds(600),now,PageRequest.of(0,20))){try{worker.process(id);}catch(org.springframework.core.task.TaskRejectedException busy){break;}catch(Exception failure){log.warn("Report dispatch failed run={} type={}",id,failure.getClass().getSimpleName());}}}
}
