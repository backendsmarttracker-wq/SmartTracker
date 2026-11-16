package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportCalendarTest {
    @Test void convertsLocalTimeAndRejectsDstGap() {
        assertEquals(Instant.parse("2026-11-12T06:00:00Z"),ReportCalendar.first("2026-11-12T09:00","Africa/Nairobi"));
        assertThrows(BadRequestException.class,()->ReportCalendar.first("2026-03-08T02:30","America/New_York"));
        assertThrows(BadRequestException.class,()->ReportCalendar.first("2026-11-12T09:00","Invalid/Zone"));
    }
    @Test void monthlyAnchorReturnsToOriginalDayAfterFebruary() {
        var january=Instant.parse("2027-01-31T06:00:00Z");
        var february=ReportCalendar.next(january,"MONTHLY","Africa/Nairobi","09:00",31);
        assertEquals(Instant.parse("2027-02-28T06:00:00Z"),february);
        assertEquals(Instant.parse("2027-03-31T06:00:00Z"),ReportCalendar.next(february,"MONTHLY","Africa/Nairobi","09:00",31));
    }
    @Test void dailyRecurrenceKeepsWallClockAcrossDst() {
        var before=ReportCalendar.first("2026-03-07T09:00","America/New_York");
        assertEquals(Instant.parse("2026-03-08T13:00:00Z"),ReportCalendar.next(before,"DAILY","America/New_York","09:00",7));
    }
    @Test void nonexistentFutureTimeShiftsOnlyThatDay() {
        var before=ReportCalendar.first("2026-03-07T02:30","America/New_York");
        var shifted=ReportCalendar.next(before,"DAILY","America/New_York","02:30",7);
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"),shifted);
        assertEquals(Instant.parse("2026-03-09T06:30:00Z"),ReportCalendar.next(shifted,"DAILY","America/New_York","02:30",7));
    }
    @Test void resumesWithOneCatchUpAndNextFutureOccurrence() {
        var previous=Instant.parse("2026-11-01T06:00:00Z");var now=Instant.parse("2026-11-11T12:00:00Z");
        assertEquals(Instant.parse("2026-11-12T06:00:00Z"),ReportCalendar.after(previous,"DAILY","Africa/Nairobi","09:00",1,now));
        assertNull(ReportCalendar.after(previous,"ONCE","Africa/Nairobi","09:00",1,now));
    }
}
