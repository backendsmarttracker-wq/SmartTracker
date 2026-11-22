package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecipientRulesTest {
    @Test void trimsAndDeduplicatesCaseInsensitivelyAcrossListsKeepingTheFirstField() {
        var result = RecipientRules.normalise(List.of(" Ops@Example.test ", "ops@example.test", "lead@example.test"),
                List.of("OPS@example.test", "finance@example.test", "", " "), List.of("lead@EXAMPLE.test", "audit@example.test", "Finance@example.test"), true);
        assertEquals(List.of("Ops@Example.test", "lead@example.test"), result.to());
        assertEquals(List.of("finance@example.test"), result.cc());
        assertEquals(List.of("audit@example.test"), result.bcc());
        assertEquals(4, result.total());
    }
    @Test void emailDeliveryNeedsAToRecipientEvenWithCcAndBcc() {
        var error = assertThrows(BadRequestException.class, () -> RecipientRules.normalise(List.of(), List.of("cc@example.test"), List.of("bcc@example.test"), true));
        assertTrue(error.getMessage().contains("To"));
        assertDoesNotThrow(() -> RecipientRules.normalise(null, null, null, false));
    }
    @Test void atMostFiftyDistinctRecipientsInTotal() {
        var to = IntStream.range(0, 30).mapToObj(i -> "to" + i + "@example.test").toList();
        var cc = IntStream.range(0, 20).mapToObj(i -> "cc" + i + "@example.test").toList();
        assertEquals(50, RecipientRules.normalise(to, cc, List.of("TO0@example.test"), true).total(), "duplicates do not count towards the limit");
        var error = assertThrows(BadRequestException.class, () -> RecipientRules.normalise(to, cc, List.of("one-more@example.test"), true));
        assertTrue(error.getMessage().contains("50"));
    }
    @Test void invalidAddressesAreNamedWithTheirField() {
        for (var invalid : List.of("plain", "no-at.example.test", "a@b", "two@@example.test", "a b@example.test", "x@-bad.test", "Name <a@example.test>", "a@example.test\r\nBcc: x@example.test", "a".repeat(65) + "@example.test")) {
            var error = assertThrows(BadRequestException.class, () -> RecipientRules.normalise(List.of("ok@example.test"), List.of(invalid), List.of(), true), invalid);
            assertTrue(error.getMessage().contains("in Cc"), error.getMessage());
            assertFalse(error.getMessage().contains("\n"));
        }
        for (var valid : List.of("first.last+tag@sub.example.co.ke", "o'neil@example.test", "x@xn--80ak6aa92e.xn--p1ai"))
            assertTrue(RecipientRules.valid(valid), valid);
    }
}
