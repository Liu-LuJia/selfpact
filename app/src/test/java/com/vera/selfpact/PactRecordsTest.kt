package com.vera.selfpact

import org.junit.Assert.*
import org.junit.Test

/** JVM tests of the same policy and projection used by SQLite transactions and Compose. */
class PactRecordsTest {
    private fun pact(id: String = "p", status: String = "open", recurring: Boolean = false, due: Long = 100) =
        Pact(id, "承诺", "完成标准", due, "处罚", 300, recurring, 24, 0, status)
    private fun event(id: String, kind: String, penaltyId: String = "", detail: String = "",
                      reason: String = "", before: String = "", after: String = "") =
        PactEvent(id, "p", penaltyId, kind, "当时的承诺", detail, 10, 10,
            reason = reason, before = before, after = after)
    private fun penalty(id: String = "r", pactId: String = "p", status: String = "open", due: Long = 50) =
        Responsibility(id, pactId, "承诺", "处罚", due, 0, status)

    @Test fun removedDecisionCannotBeWithdrawnAgain() {
        val done = event("done", "fulfilled")
        val snapshot = PactSnapshot(listOf(pact()), events = listOf(event("new", "created")))
        assertTrue(projectRecords(snapshot).isEmpty())
        assertEquals(1, snapshot.events.size)
        assertFalse(OutcomeIndex(snapshot).canWithdraw(done))
    }
    @Test fun aNewDecisionAfterWithdrawalIsTheOnlyCurrentResult() {
        val first = event("first", "breach", "old")
        val done = event("done", "fulfilled")
        val snapshot = PactSnapshot(listOf(pact(status = "fulfilled")), emptyList(), listOf(done))
        val row = projectRecords(snapshot).single()
        assertEquals("fulfilled", row.category)
        assertEquals(done.id, row.outcomeId)
        assertFalse(OutcomeIndex(snapshot).canWithdraw(first))
        assertTrue(row.withdrawable)
    }
    @Test fun lossPreventsWithdrawingTheUnderlyingBreach() {
        val breach = event("breach", "breach", "r", reason = "违约原因")
        val loss = event("loss", "lost", "r", reason = "失信原因")
        val snapshot = PactSnapshot(listOf(pact(status = "breached")), listOf(penalty(status = "lost")), listOf(breach, loss))
        assertFalse(OutcomeIndex(snapshot).canWithdraw(breach))
        val row = projectRecords(snapshot).single()
        assertEquals("lost", row.category)
        assertEquals("违约原因", row.reason)
        assertEquals("失信原因", row.lossReason)
        assertFalse(row.withdrawable)
    }
    @Test fun oldCorrectionDoesNotMakeLossHistoryWithdrawable() {
        val breach = event("breach", "breach", "r")
        val snapshot = PactSnapshot(listOf(pact(status = "breached")), listOf(penalty(status = "done")),
            listOf(breach, event("loss", "lost", "r"), event("correction", "correction", "r")))
        assertFalse(OutcomeIndex(snapshot).canWithdraw(breach))
        assertTrue(projectRecords(snapshot).single().corrected)
    }
    @Test fun anotherRecurringOccurrenceWithLossStaysUntouched() {
        val first = event("first", "rule_fulfilled")
        val breach = event("breach", "breach", "r")
        val snapshot = PactSnapshot(listOf(pact(recurring = true)), listOf(penalty(status = "lost")),
            listOf(first, breach, event("loss", "lost", "r")))
        assertTrue(OutcomeIndex(snapshot).canWithdraw(first))
        val after = snapshot.copy(events = snapshot.events.filter { it.id != first.id })
        assertEquals("lost", projectRecords(after).single().category)
    }
    @Test fun pausedRuleDoesNotBecomeActiveThroughWithdrawal() {
        val done = event("done", "rule_fulfilled")
        val snapshot = PactSnapshot(listOf(pact(status = "paused", recurring = true)), events = listOf(done))
        assertFalse(OutcomeIndex(snapshot).canWithdraw(done))
    }
    @Test fun amendmentShowsStoredVersionsAndReason() {
        val amendment = event("amend", "amended", reason = "计划变化", before = "原承诺", after = "新承诺")
        val snapshot = PactSnapshot(listOf(pact()), events = listOf(amendment))
        val row = projectRecords(snapshot).single()
        assertEquals("amended", row.category)
        assertEquals("原承诺", row.before)
        assertEquals("新承诺", row.after)
        assertEquals("计划变化", row.reason)
        assertFalse(row.withdrawable)
    }
    @Test fun legacyAmendmentTextIsReadableWithoutChangingIt() {
        val detail = "原因：行程变化\n\n原约定：\n原标准\n原截止\n\n新约定：\n新标准\n新截止"
        val old = event("amend", "amended", detail = detail)
        val row = projectRecords(PactSnapshot(listOf(pact()), events = listOf(old))).single()
        assertEquals("行程变化", row.reason)
        assertEquals("原标准\n原截止", row.before)
        assertEquals("新标准\n新截止", row.after)
        assertEquals(detail, old.detail)
    }
    @Test fun unrecognizedLegacyAmendmentKeepsItsFullText() {
        val row = projectRecords(PactSnapshot(listOf(pact()), events = listOf(event("amend", "amended", detail = "旧格式原文")))).single()
        assertEquals("旧格式原文", row.legacyDetail)
    }
    @Test fun pendingPenaltiesShareTheContractListAndDeadlineOrder() {
        val snapshot = PactSnapshot(listOf(pact(), pact("other", "breached"), pact("long", recurring = true)),
            listOf(penalty(pactId = "other"), penalty("finished", "other", "done"),
                penalty("cancelled", "other", "cancelled"), penalty("long-r", "long")))
        assertEquals(listOf("r", "p"), contractEntries(snapshot, 0).map { it.key })
        assertEquals(listOf("long-r", "long"), contractEntries(snapshot, 1).map { it.key })
        assertEquals(listOf("other"), contractEntries(snapshot, 2).map { it.key })
    }
    @Test fun mergedCommitmentKeepsLegacyTextWithoutDuplication() {
        val old = pact()
        assertEquals("承诺\n完成标准", pactCommitment(old))
        assertEquals("承诺", pactCommitment(old.copy(standard = "承诺")))
        assertEquals("承诺\n完成标准", pactCommitment(old.copy(standard = "承诺\n完成标准")))
    }
    @Test fun sameMinuteBreachesKeepSeparateReasonsAndResponsibilities() {
        val first = event("first", "breach", "r", reason = "上午").copy(notes = "当时备注")
        val second = event("second", "breach", "r2", reason = "下午")
        val snapshot = PactSnapshot(listOf(pact(recurring = true).copy(notes = "新备注")),
            listOf(penalty(), penalty("r2", due = 80)), listOf(first, second))
        assertEquals("上午", breachReason(snapshot, "r"))
        assertEquals("下午", breachReason(snapshot, "r2"))
        val rows = projectRecords(snapshot)
        assertEquals(2, rows.size)
        assertEquals("当时备注", rows.first { it.key == "first" }.notes)
        assertEquals(80L, rows.first { it.key == "second" }.penaltyDue)
    }
    @Test fun notesEditingStopsAtDeadlineOrClosure() {
        assertTrue(canEditNotes(pact(), 99))
        assertFalse(canEditNotes(pact(), 100))
        assertFalse(canEditNotes(pact(status = "fulfilled"), 99))
        assertTrue(canEditNotes(pact(recurring = true), 1000))
        assertFalse(canEditNotes(pact(status = "paused", recurring = true), 1))
    }
    @Test fun legacyReasonFallbackDoesNotExposeOldStatusText() {
        assertEquals("原因", eventReason(event("b", "breach", detail = "原因\n违约责任：处罚")))
        assertEquals("", eventReason(event("b", "breach", detail = "手动确认未完成")))
    }
}
