package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import java.time.*;
import java.util.List;

public final class ReportCalendar {
    private ReportCalendar() {}
    public static Instant first(String value,String zone){
        try{var local=LocalDateTime.parse(value);var timeZone=ZoneId.of(zone);if(timeZone.getRules().getValidOffsets(local).isEmpty())throw new BadRequestException("This time does not occur in the selected time zone");return local.atZone(timeZone).toInstant();}
        catch(BadRequestException invalid){throw invalid;}catch(Exception invalid){throw new BadRequestException("Choose a valid next run and IANA time zone");}
    }
    public static Instant next(Instant previous,String frequency,String zone,String localTime,int anchorDay){
        if(frequency.equals("ONCE"))return null;
        var timeZone=ZoneId.of(zone);var date=previous.atZone(timeZone).toLocalDate();
        date=switch(frequency){case "DAILY"->date.plusDays(1);case "WEEKLY"->date.plusWeeks(1);case "MONTHLY"->{var month=YearMonth.from(date).plusMonths(1);yield month.atDay(Math.min(anchorDay,month.lengthOfMonth()));}default->throw new BadRequestException("Choose a supported frequency");};
        return date.atTime(LocalTime.parse(localTime)).atZone(timeZone).toInstant();
    }
    public static Instant after(Instant previous,String frequency,String zone,String localTime,int anchorDay,Instant now){
        if(!List.of("ONCE","DAILY","WEEKLY","MONTHLY").contains(frequency))throw new BadRequestException("Choose a supported frequency");
        Instant next=next(previous,frequency,zone,localTime,anchorDay);int attempts=0;
        while(next!=null&&!next.isAfter(now)){if(++attempts>50000)throw new BadRequestException("Schedule is too far in the past");next=next(next,frequency,zone,localTime,anchorDay);}
        return next;
    }
}
