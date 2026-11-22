package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.FleetReportCatalog;
import com.trackpro.service.ResendEmailClient;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ReportDeliveryWorker {
    private static final Logger log=LoggerFactory.getLogger(ReportDeliveryWorker.class);
    static final int MAX_ATTEMPTS=3;
    static final String NOT_CONFIGURED="Email was not sent because email delivery is not set up on this server yet. The report is available to download from the run history.";
    private final ReportScheduleService schedules;private final FleetReportCatalog reports;private final ResendEmailClient email;private final long maxAttachmentBytes;private final String appUrl;
    public ReportDeliveryWorker(ReportScheduleService schedules,FleetReportCatalog reports,ResendEmailClient email,
            @Value("${trackpro.reports.email.max-attachment-bytes:7340032}") long maxAttachmentBytes,@Value("${trackpro.reports.email.app-url:}") String appUrl){
        this.schedules=schedules;this.reports=reports;this.email=email;this.maxAttachmentBytes=maxAttachmentBytes;this.appUrl=appUrl==null?"":appUrl.replaceAll("/+$","");
    }
    private record Addressee(String address,String field){}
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
            if(configuration.channel().equals("EMAIL")){email(work,artifact);return;}
            schedules.finish(work,"COMPLETED",null);
        }catch(Exception failure){String message=failure instanceof BadRequestException||failure instanceof org.springframework.security.access.AccessDeniedException?failure.getMessage():"Report generation or delivery failed. Try again or contact support.";schedules.finish(work,"FAILED",message);log.warn("Report delivery failed run={} type={}",work.id(),failure.getClass().getSimpleName());}
        finally{SecurityContextHolder.setContext(before);}
    }

    /** One message to To/Cc/Bcc. Recipients already accepted by the provider in an earlier attempt are not sent again. */
    private void email(ReportScheduleService.Work work,ReportScheduleService.Artifact artifact){
        var addressees=work.configuration().addressees();var delivered=new HashSet<String>();work.deliveredRecipients().forEach(address->delivered.add(RecipientRules.key(address)));
        var all=new ArrayList<Addressee>();addressees.to().forEach(address->all.add(new Addressee(address,"TO")));addressees.cc().forEach(address->all.add(new Addressee(address,"CC")));addressees.bcc().forEach(address->all.add(new Addressee(address,"BCC")));
        if(all.isEmpty()){schedules.finish(work,"PARTIAL",null,"This schedule has no email recipients. The report is available to download from the run history.");return;}
        var earlier=all.stream().filter(item->delivered.contains(RecipientRules.key(item.address()))).toList();
        var pending=all.stream().filter(item->!delivered.contains(RecipientRules.key(item.address()))).toList();
        Instant now=Instant.now();
        if(pending.isEmpty()){schedules.finish(work,"COMPLETED",null);return;}
        if(!schedules.emailConfigured()){
            schedules.deliveries(work,results(earlier,pending,"SKIPPED","Email delivery is not configured",null,now),null);
            schedules.finish(work,"PARTIAL",null,NOT_CONFIGURED);return;
        }
        if(!schedules.mayDeliver(work)){schedules.finish(work,"CANCELLED","The schedule or access changed before delivery");return;}
        var message=message(work,artifact,pending);
        String key="report-"+work.id()+"-"+UUID.nameUUIDFromBytes(String.join(",",pending.stream().map(item->item.field()+":"+RecipientRules.key(item.address())).toList()).getBytes(StandardCharsets.UTF_8));
        try{
            String messageId=email.sendMessage(message,key);
            schedules.deliveries(work,results(earlier,pending,"SENT",null,messageId,Instant.now()),messageId);
            schedules.finish(work,"COMPLETED",null);
        }catch(ResendEmailClient.ProviderException failure){
            log.warn("Report email failed run={} attempt={} status={} retryable={}",work.id(),work.attempt(),failure.status(),failure.retryable());
            if(failure.retryable()&&work.attempt()<MAX_ATTEMPTS){
                Instant next=Instant.now().plus(Duration.ofMinutes(2L*(long)Math.pow(4,work.attempt()-1)));
                schedules.deliveries(work,results(earlier,pending,"RETRYING",failure.getMessage(),null,Instant.now()),null);
                schedules.retryLater(work,failure.getMessage()+". Retrying automatically.",next);return;
            }
            schedules.deliveries(work,results(earlier,pending,"FAILED",failure.getMessage(),null,Instant.now()),null);
            schedules.finish(work,"PARTIAL",null,"Email was not sent: "+failure.getMessage()+". The report is available to download from the run history.");
        }
    }

    private static List<ReportScheduleService.Delivery> results(List<Addressee> earlier,List<Addressee> pending,String status,String error,String messageId,Instant at){
        var results=new ArrayList<ReportScheduleService.Delivery>();
        earlier.forEach(item->results.add(new ReportScheduleService.Delivery(item.address(),item.field(),"SENT",null,null,null)));
        pending.forEach(item->results.add(new ReportScheduleService.Delivery(item.address(),item.field(),status,messageId,error,at)));
        return results;
    }

    /** Builds subject, bodies and attachment; files above the attachment limit are linked from the run history instead. */
    ResendEmailClient.Message message(ReportScheduleService.Work work,ReportScheduleService.Artifact artifact,List<Addressee> pending){
        var configuration=work.configuration();
        var to=new ArrayList<String>();var cc=new ArrayList<String>();var bcc=new ArrayList<String>();
        for(var item:pending){List<String> list=switch(item.field()){case "CC"->cc;case "BCC"->bcc;default->to;};list.add(item.address());}
        // A recovered attempt may only have Cc left; the provider needs a To, so Cc moves up. Bcc never becomes visible.
        if(to.isEmpty()&&!cc.isEmpty()){to.addAll(cc);cc.clear();}
        // Only Bcc left: address the sender itself, as mail clients do for undisclosed recipients.
        if(to.isEmpty())to.add(email.properties().fromEmail());
        ZoneId zone=scheduleZone(configuration.timeZone());
        var day=DateTimeFormatter.ofPattern("d MMM yyyy",Locale.ENGLISH).withZone(zone);var time=DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm",Locale.ENGLISH).withZone(zone);
        String title=reportTitle(configuration.reportKind());
        String period=time.format(work.from())+" – "+time.format(work.to());
        String subject=configuration.name()+" · "+title+" · "+day.format(work.from())+" – "+day.format(work.to());
        boolean attach=artifact.content().length<=maxAttachmentBytes;
        String size=String.format(Locale.ENGLISH,"%.1f MB",artifact.content().length/1048576.0);
        String location=appUrl.isBlank()?null:appUrl+(configuration.area().equals("maintenance")?"/app/maintenance/delivery":"/app/reports/schedules");
        String fileLine=attach?"The report is attached ("+artifact.fileName()+").":"The report ("+size+") is too large to attach. Sign in to Smart Tracker"+(location==null?"":" at "+location)+" and open the schedule's execution history to download it.";
        String text="Smart Tracker scheduled report\n\nSchedule: "+configuration.name()+"\nReport: "+title+"\nPeriod: "+period+"\nTime zone: "+configuration.timeZone()+"\nFormat: "+(configuration.format().equals("xlsx")?"Excel (.xlsx)":"CSV (.csv)")+(work.rowCount()==null?"":"\nRows: "+work.rowCount())+"\n\n"+fileLine+"\n\nYou are receiving this because you are a recipient of this scheduled report. Ask your Smart Tracker administrator to change the recipients.";
        String html="<h2 style=\"margin:0 0 12px\">"+html(configuration.name())+"</h2><table cellpadding=\"4\" style=\"border-collapse:collapse;font-size:14px\">"
                +row("Report",title)+row("Period",period)+row("Time zone",configuration.timeZone())+row("Format",configuration.format().equals("xlsx")?"Excel (.xlsx)":"CSV (.csv)")+(work.rowCount()==null?"":row("Rows",String.valueOf(work.rowCount())))+"</table>"
                +"<p>"+(attach||location==null?html(fileLine):html(fileLine).replace(html(location),"<a href=\""+html(location)+"\">"+html(location)+"</a>"))+"</p>"
                +"<p style=\"color:#667085;font-size:12px\">You are receiving this because you are a recipient of this scheduled report. Ask your Smart Tracker administrator to change the recipients.</p>";
        var attachments=attach?List.of(new ResendEmailClient.Attachment(artifact.fileName(),artifact.contentType().split(";")[0].trim(),Base64.getEncoder().encodeToString(artifact.content()))):List.<ResendEmailClient.Attachment>of();
        return new ResendEmailClient.Message(to,cc,bcc,subject,html,text,attachments);
    }
    private String reportTitle(String kind){try{return reports.definition(kind).title();}catch(RuntimeException unknown){return kind;}}
    private static String row(String label,String value){return "<tr><td style=\"color:#667085\">"+html(label)+"</td><td>"+html(value)+"</td></tr>";}
    private static String html(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    /** Scheduled reports group days in the schedule's own time zone. */
    private static ZoneId scheduleZone(String zone){try{return zone==null||zone.isBlank()?ZoneOffset.UTC:ZoneId.of(zone);}catch(DateTimeException invalid){return ZoneOffset.UTC;}}
}
