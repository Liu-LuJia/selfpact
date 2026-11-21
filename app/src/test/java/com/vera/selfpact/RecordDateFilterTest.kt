package com.vera.selfpact

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RecordDateFilterTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private val day = LocalDate.of(2026, 10, 15).toEpochDay()
    private fun time(text: String) = Instant.parse(text).toEpochMilli()
    @Test fun allDatesIncludesAnyTimestamp() {
        assertTrue(recordInDateRange(0, null, null, zone))
    }
    @Test fun selectedDayIncludesBothLocalBoundaries() {
        assertTrue(recordInDateRange(time("2026-10-14T16:00:00Z"), day, day, zone))
        assertTrue(recordInDateRange(time("2026-10-15T15:59:59.999Z"), day, day, zone))
        assertFalse(recordInDateRange(time("2026-10-14T15:59:59.999Z"), day, day, zone))
        assertFalse(recordInDateRange(time("2026-10-15T16:00:00Z"), day, day, zone))
    }
    @Test fun endDateIsInclusiveAcrossMonthBoundary() {
        val start = LocalDate.of(2026, 9, 30).toEpochDay()
        val end = LocalDate.of(2026, 10, 1).toEpochDay()
        assertTrue(recordInDateRange(time("2026-10-01T15:59:59Z"), start, end, zone))
        assertFalse(recordInDateRange(time("2026-10-01T16:00:00Z"), start, end, zone))
    }
    @Test fun daylightSavingDayIsNotAssumedToBe24Hours() {
        val d = LocalDate.of(2026, 11, 1).toEpochDay()
        val ny = ZoneId.of("America/New_York")
        assertTrue(recordInDateRange(time("2026-11-02T04:59:59Z"), d, d, ny))
        assertFalse(recordInDateRange(time("2026-11-02T05:00:00Z"), d, d, ny))
    }
    @Test fun amendmentUsesTheNewPromiseButDoesNotRewriteHistory() {
        val record = PactRecord("r", "p", "旧承诺", "amended", 0, before = "承诺：旧承诺", after = "承诺：新承诺\n处罚：其他")
        assertEquals("新承诺", recordCardTitle(record))
        assertEquals("承诺：旧承诺", record.before)
    }
    @Test fun unknownLegacyAmendmentKeepsItsOriginalTitle() {
        val record = PactRecord("r", "p", "承诺", "amended", 0, legacyDetail = "旧格式")
        assertEquals("承诺", recordCardTitle(record))
    }
}
