package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.FleetReportCatalog;
import com.trackpro.service.ResendEmailClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ReportDeliveryWorker {
    private static final Logger log=LoggerFactory.getLogger(ReportDeliveryWorker.class);
    private final ReportScheduleService schedules;private final FleetReportCatalog reports;private final ResendEmailClient email;
    public ReportDeliveryWorker(ReportScheduleService schedules,FleetReportCatalog reports,ResendEmailClient email){this.schedules=schedules;this.reports=reports;this.email=email;}
    @Async("reportExecutor")
    public void process(UUID id){
        Optional<ReportScheduleService.Work> claimed;try{claimed=schedules.claim(id,Instant.now());}catch(Exception failure){log.warn("Report claim failed run={} type={}",id,failure.getClass().getSimpleName());return;}if(claimed.isEmpty())return;var work=claimed.get();var before=SecurityContextHolder.getContext();var context=SecurityContextHolder.createEmptyContext();var snapshot=work.access();var principal=new TrackProUserPrincipal(snapshot.userId(),snapshot.email(),"",true,snapshot.roles());context.setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));SecurityContextHolder.setContext(context);
        try{
            if(!schedules.mayDeliver(work)){schedules.finish(work,"CANCELLED","The schedule or access changed before delivery");return;}
            var configuration=work.configuration();var artifact=work.existingArtifact();
            if(artifact==null){
                var definition=reports.definition(configuration.reportKind());var rows=reports.rows(configuration.reportKind(),work.from(),work.to(),configuration.organisationIds(),scheduleZone(configuration.timeZone()));
                if(rows.size()>100000)throw new BadRequestException("This report exceeds the delivery row limit. Choose a shorter period.");
                byte[] content=configuration.format().equals("xlsx")?ReportFileWriter.xlsx(definition,rows):ReportFileWriter.csv(definition,rows).getBytes(StandardCharsets.UTF_8);
                String type=configuration.format().equals("xlsx")?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"text/csv; charset=utf-8";
                String file=configuration.reportKind()+"-"+work.to().toString().substring(0,10)+"-"+work.id().toString().substring(0,8)+"."+configuration.format();
                if(!schedules.mayDeliver(work)){schedules.finish(work,"CANCELLED","The schedule or access changed before delivery");return;}
                schedules.artifact(work,file,type,content,rows.size());artifact=new ReportScheduleService.Artifact(file,type,content);
            }
            if(configuration.channel().equals("EMAIL")){
                if(!schedules.emailConfigured())throw new BadRequestException("Email delivery is not configured");
                var attachment=new ResendEmailClient.Attachment(artifact.fileName(),artifact.contentType(),Base64.getEncoder().encodeToString(artifact.content()));
                String text="Smart Tracker · "+configuration.name()+"\nReport period: "+work.from()+" to "+work.to()+"\nTime zone: "+configuration.timeZone()+"\nThe report is attached.";
                String html="<h2>"+html(configuration.name())+"</h2><p>Smart Tracker report</p><p>Period: "+html(work.from().toString())+" to "+html(work.to().toString())+"</p><p>Time zone: "+html(configuration.timeZone())+"</p><p>The report is attached.</p>";
                for(String recipient:configuration.recipients()){
                    if(work.deliveredRecipients().contains(recipient))continue;
                    if(!schedules.mayDeliver(work)){schedules.finish(work,"CANCELLED","The schedule or access changed before delivery");return;}
                    String recipientKey=UUID.nameUUIDFromBytes(recipient.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)).toString();
                    email.sendScheduledReport(recipient,attachment,"Smart Tracker · "+configuration.name(),html,text,"report-"+work.id()+"-"+recipientKey);schedules.delivered(work,recipient);
                }
            }
            schedules.finish(work,"COMPLETED",null);
        }catch(Exception failure){String message=failure instanceof BadRequestException||failure instanceof org.springframework.security.access.AccessDeniedException?failure.getMessage():"Report generation or delivery failed. Try again or contact support.";schedules.finish(work,"FAILED",message);log.warn("Report delivery failed run={} type={}",work.id(),failure.getClass().getSimpleName());}
        finally{SecurityContextHolder.setContext(before);}
    }
    private static String html(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    /** Scheduled reports group days in the schedule's own time zone. */
    private static java.time.ZoneId scheduleZone(String zone){try{return zone==null||zone.isBlank()?java.time.ZoneOffset.UTC:java.time.ZoneId.of(zone);}catch(java.time.DateTimeException invalid){return java.time.ZoneOffset.UTC;}}
}
