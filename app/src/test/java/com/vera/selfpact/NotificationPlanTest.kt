package com.vera.selfpact

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class NotificationPlanTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private val now = Instant.parse("2026-10-15T04:00:00Z").toEpochMilli()
    private val options = NotificationOptions(true, true, true, true, now, now)
    private fun pact(id: String = "p", due: Long = now + MINUTE_MS, status: String = "open", long: Boolean = false) =
        Pact(id, "承诺", "承诺", due, "处罚", now + HOUR_MS, long, 24, now - HOUR_MS, status)
    private fun penalty(id: String = "r", due: Long = now + 2 * MINUTE_MS, status: String = "open") =
        Responsibility(id, "p", "承诺", "处罚", due, now, status)
    private fun plan(snapshot: PactSnapshot = PactSnapshot(), config: NotificationOptions = options,
                     time: Long = now, settle: Boolean = false, start: Int = 22 * 60 + 30,
                     end: Int = 23 * 60, popup: String = "") =
        notificationPlan(snapshot, config, time, settle, start, end, popup, zone)

    @Test fun masterOffHasNoSchedule() {
        assertTrue(plan(PactSnapshot(listOf(pact())), options.copy(enabled = false), settle = true).isEmpty())
    }
    @Test fun onlyPendingShortPromisesAndOpenPenaltiesAreScheduled() {
        val snapshot = PactSnapshot(listOf(pact(), pact("done", status = "fulfilled"), pact("long", long = true)),
            listOf(penalty(), penalty("done", status = "done"), penalty("lost", status = "lost")))
        assertEquals(listOf("task", "penalty"), plan(snapshot).map { it.kind })
    }
    @Test fun enablingDoesNotReplayOldDeadlines() {
        val old = pact(due = now - HOUR_MS)
        assertTrue(plan(PactSnapshot(listOf(old))).isEmpty())
        assertEquals(1, plan(PactSnapshot(listOf(old.copy(created = now)))).size)
    }
    @Test fun newlyCreatedOverduePenaltyCanNotify() {
        assertEquals(1, remindersDue(plan(PactSnapshot(responsibilities = listOf(penalty(due = now - MINUTE_MS)))), now).size)
    }
    @Test fun dueBoundaryAndNextTimeAreExact() {
        val items = plan(PactSnapshot(listOf(pact()), listOf(penalty())))
        assertTrue(remindersDue(items, now).isEmpty())
        assertEquals(now + MINUTE_MS, nextReminderTime(items, now))
        assertEquals("task", remindersDue(items, now + MINUTE_MS).single().kind)
        assertEquals(now + 2 * MINUTE_MS, nextReminderTime(items, now + MINUTE_MS))
        assertNull(nextReminderTime(items, now + 3 * MINUTE_MS))
    }
    @Test fun amendmentReplacesTheOldReminderKeyAndTime() {
        val before = plan(PactSnapshot(listOf(pact()))).single()
        val after = plan(PactSnapshot(listOf(pact(due = now + HOUR_MS)))).single()
        assertNotEquals(before.key, after.key)
        assertEquals(now + HOUR_MS, after.due)
    }
    @Test fun completionAndWithdrawalRemoveAssociatedPenaltyNotification() {
        val before = PactSnapshot(listOf(pact(status = "breached")), listOf(penalty()))
        assertEquals("penalty", plan(before).single().kind)
        val after = PactSnapshot(listOf(pact()))
        assertEquals("task", plan(after).single().kind)
        assertTrue(plan(before.copy(responsibilities = listOf(penalty(status = "done")))).isEmpty())
    }
    @Test fun categorySwitchesAreIndependent() {
        val snapshot = PactSnapshot(listOf(pact()), listOf(penalty()))
        assertEquals("penalty", plan(snapshot, options.copy(tasks = false)).single().kind)
        assertEquals("task", plan(snapshot, options.copy(penalties = false)).single().kind)
        assertTrue(plan(config = options.copy(settlement = false), settle = true).isEmpty())
    }
    @Test fun settlementBeginsAtConfiguredLocalTime() {
        val items = plan(settle = true)
        assertEquals(Instant.parse("2026-10-15T14:30:00Z").toEpochMilli(), items.first().due)
        assertEquals("settlement:2026-10-15", items.first().key)
    }
    @Test fun crossMidnightKeepsPreviousDateAndExpiresAtEnd() {
        val midnight = Instant.parse("2026-10-15T16:10:00Z").toEpochMilli()
        val items = plan(time = midnight, settle = true, start = 23 * 60 + 30, end = 30)
        val active = remindersDue(items, midnight).single()
        assertEquals("settlement:2026-10-15", active.key)
        assertEquals(Instant.parse("2026-10-15T16:30:00Z").toEpochMilli(), nextReminderTime(items, midnight))
        assertTrue(remindersDue(items, active.expires).isEmpty())
    }
    @Test fun popupAlreadyShownSuppressesThatDaysBanner() {
        val evening = Instant.parse("2026-10-15T14:40:00Z").toEpochMilli()
        assertTrue(remindersDue(plan(time = evening, settle = true, popup = "2026-10-15"), evening).isEmpty())
    }
    @Test fun deferSuppressesPopupOnlyForCurrentForegroundSession() {
        assertFalse(settlementPopupDue(foreground = true, deferredThisSession = true, scheduleDue = true))
        assertTrue(settlementPopupDue(foreground = true, deferredThisSession = false, scheduleDue = true))
    }
    @Test fun popupDoesNotOpenWhileAppIsInBackground() {
        assertFalse(settlementPopupDue(foreground = false, deferredThisSession = false, scheduleDue = true))
    }
    @Test fun editingWindowDoesNotCreateANewDailyReceipt() {
        assertEquals(plan(settle = true).first().key, plan(settle = true, start = 21 * 60).first().key)
    }
    @Test fun invalidWindowCannotCreateAnAlarmLoop() {
        assertTrue(plan(settle = true, start = 60, end = 60).isEmpty())
        assertTrue(plan(settle = true, start = -1).isEmpty())
    }
    @Test fun localSettlementFollowsDaylightSavingTime() {
        val time = Instant.parse("2026-03-07T18:00:00Z").toEpochMilli()
        val items = notificationPlan(PactSnapshot(), options, time, true, 9 * 60, 10 * 60, "", ZoneId.of("America/New_York"))
        assertEquals(Instant.parse("2026-03-08T13:00:00Z").toEpochMilli(), items.first().due)
    }
    @Test fun receiptsSurviveFulfillmentAndUndoAtSameDeadlineButNotRemovedPenalties() {
        val p = pact()
        val done = PactSnapshot(listOf(p.copy(status = "fulfilled")))
        assertTrue(reminderReceiptKeys(done, emptyList()).contains("task:${p.id}:${p.due}"))
        assertFalse(reminderReceiptKeys(done, emptyList()).contains("penalty:r:${now + 2 * MINUTE_MS}"))
    }
    @Test fun expiredSettlementReceiptSurvivesUntilAfterTheDayEnds() {
        val afterEnd = Instant.parse("2026-10-15T15:10:00Z").toEpochMilli()
        val futureOnly = plan(time = afterEnd, settle = true)
        assertFalse(futureOnly.any { it.key == "settlement:2026-10-15" })
        assertTrue(reminderReceiptKeys(PactSnapshot(), futureOnly, afterEnd, zone).contains("settlement:2026-10-15"))
    }
    @Test fun equalDeadlinesAreAllDueTogether() {
        val items = plan(PactSnapshot(listOf(pact(), pact("other")), listOf(penalty(due = now + MINUTE_MS))))
        assertEquals(3, remindersDue(items, now + MINUTE_MS).size)
    }
}
