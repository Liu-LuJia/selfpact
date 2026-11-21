package com.vera.selfpact

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

/** Isolated Android SQLite tests; never touches the user's production database. */
class PactRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var repo: PactRepository
    private lateinit var databaseName: String
    private var clock = 1_800_000_000_000L
    private var start = clock
    @Before fun before() {
        clock = 1_800_000_000_000L; start = clock
        databaseName = "selfpact_test_${UUID.randomUUID()}.db"
        repo = PactRepository(context, databaseName) { clock }
    }
    @After fun after() { repo.close(); context.deleteDatabase(databaseName) }
    private fun create(longTerm: Boolean = false): Pact {
        repo.create("测试承诺", "标准", start + HOUR_MS, "责任", start + 3 * HOUR_MS, longTerm, 2)
        return repo.snapshot().pacts.last()
    }
    private fun fails(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } catch (_: IllegalStateException) { }
    }
    @Test fun deadlineDoesNotAutomaticallyChangeStatus() {
        create(); clock += 10 * HOUR_MS
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
    }
    @Test fun manualFulfillmentAfterDeadlineIsStillFulfillment() {
        val p = create(); clock += 5 * HOUR_MS
        repo.decideTask(p.id, true)
        assertEquals("fulfilled", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
    }
    @Test fun manualBreachCreatesOneResponsibilityWithOriginalDeadline() {
        val p = create(); repo.decideTask(p.id, false, "未完成约定")
        fails { repo.decideTask(p.id, false, "未完成约定") }
        assertEquals(1, repo.snapshot().responsibilities.size)
        assertEquals(start + 3 * HOUR_MS, repo.snapshot().responsibilities.single().due)
    }
    @Test fun manualCompletionAfterPenaltyDeadlineDoesNotCreateLoss() {
        val p = create(); repo.decideTask(p.id, false, "未完成约定")
        val r = repo.snapshot().responsibilities.single(); clock += 5 * HOUR_MS
        repo.decidePenalty(r.id, true)
        assertEquals("done", repo.snapshot().responsibilities.single().status)
        assertEquals(0, repo.snapshot().events.count { it.kind == "lost" })
    }
    @Test fun lossIsTerminalAndOriginalReasonIsRetained() {
        val p = create(); repo.decideTask(p.id, false, "未完成约定")
        val r = repo.snapshot().responsibilities.single()
        repo.decidePenalty(r.id, false, "没有履行责任")
        fails { repo.decidePenalty(r.id, true) }
        fails { repo.decidePenalty(r.id, false, "再次点击") }
        assertEquals("lost", repo.snapshot().responsibilities.single().status)
        assertEquals("没有履行责任", repo.snapshot().events.single { it.kind == "lost" }.reason)
        assertEquals(0, repo.snapshot().events.count { it.kind == "responsibility_late" })
    }
    @Test fun breachReasonIsRequiredBeforeAnyStateChanges() {
        val p = create()
        fails { repo.decideTask(p.id, false, "   ", true) }
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        assertEquals(1, repo.snapshot().events.size)
    }
    @Test fun lossReasonIsRequiredBeforeAnyStateChanges() {
        val p = create(); repo.decideTask(p.id, false, "忘记了")
        val r = repo.snapshot().responsibilities.single()
        fails { repo.decidePenalty(r.id, false, "   ") }
        assertEquals("open", repo.snapshot().responsibilities.single().status)
        assertEquals(0, repo.snapshot().events.count { it.kind == "lost" })
    }
    @Test fun objectiveBreachProducesRecordWithoutPenalty() {
        val p = create(); repo.decideTask(p.id, false, "客观条件变化", true)
        assertEquals("breached", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        val event = repo.snapshot().events.single { it.kind == "breach" }
        assertTrue(event.objective); assertEquals("客观条件变化", event.reason)
        val row = projectRecords(repo.snapshot()).single()
        assertEquals("breach", row.category); assertTrue(row.objective)
        assertTrue(row.penaltyId.isEmpty())
    }
    @Test fun recurringObjectiveBreachesCanBeRegisteredInSameMinute() {
        val p = create(true); repo.decideTask(p.id, false, "客观条件变化", true)
        repo.decideTask(p.id, false, "第二次违反", true)
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        assertEquals(2, projectRecords(repo.snapshot()).size)
    }
    @Test fun amendmentHasItsOwnRecordWithoutDuplicatingTheOutcome() {
        val p = create()
        repo.amend(p.id, "新标准", start + 2 * HOUR_MS, "新责任", start + 4 * HOUR_MS, "客观变化")
        assertEquals("amended", projectRecords(repo.snapshot()).single().category)
        repo.decideTask(p.id, true)
        val rows = projectRecords(repo.snapshot()).filter { it.category != "amended" }
        assertEquals(1, rows.size); assertEquals("fulfilled", rows.single().category)
        assertEquals(3, repo.snapshot().events.size)
    }
    @Test fun oneContractMovesFromBreachToLossWithoutDuplicateRows() {
        val p = create(); repo.decideTask(p.id, false, "没有完成")
        assertEquals("breach", projectRecords(repo.snapshot()).single().category)
        val r = repo.snapshot().responsibilities.single(); clock += MINUTE_MS
        repo.decidePenalty(r.id, false, "没有履行")
        val row = projectRecords(repo.snapshot()).single()
        assertEquals("lost", row.category)
        assertEquals("没有完成", row.reason); assertEquals("没有履行", row.lossReason)
        assertEquals(clock, row.time); assertEquals(3, repo.snapshot().events.size)
    }
    @Test fun completingResponsibilityUpdatesTheBreachCard() {
        val p = create(); repo.decideTask(p.id, false, "没有完成")
        val r = repo.snapshot().responsibilities.single(); repo.decidePenalty(r.id, true)
        val row = projectRecords(repo.snapshot()).single()
        assertEquals("breach", row.category); assertEquals("done", row.penaltyStatus)
        assertEquals("没有完成", row.reason)
    }
    @Test fun recurringOccurrencesAreSeparatedByTime() {
        val p = create(true); repo.decideTask(p.id, true)
        clock += MINUTE_MS; repo.decideTask(p.id, false, "客观变化", true)
        clock += MINUTE_MS; repo.decideTask(p.id, true)
        val rows = projectRecords(repo.snapshot())
        assertEquals(3, rows.size); assertEquals(3, rows.map { it.key }.toSet().size)
        assertEquals(2, rows.count { it.category == "fulfilled" })
        assertEquals(3, rows.map { it.time }.toSet().size)
        assertEquals("open", repo.snapshot().pacts.single().status)
    }
    @Test fun recurringBreachUsesRegistrationTime() {
        val p = create(true); clock += 5 * HOUR_MS
        repo.decideTask(p.id, false, "未完成约定")
        repo.decideTask(p.id, false, "另一次违反")
        assertEquals(2, repo.snapshot().responsibilities.size)
        assertTrue(repo.snapshot().responsibilities.all { it.due == clock + 2 * HOUR_MS })
    }
    @Test fun recurringFulfillmentLeavesRuleActive() {
        val p = create(true); repo.decideTask(p.id, true)
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertEquals(1, repo.snapshot().events.count { it.kind == "rule_fulfilled" })
    }
    @Test fun amendmentIsRejectedAtOrAfterDeadline() {
        val p = create(); clock += HOUR_MS
        fails { repo.amend(p.id, "新标准", clock + HOUR_MS, "新责任", clock + 2 * HOUR_MS, "原因") }
    }
    @Test fun historyCannotBeDeletedOrUpdated() {
        create()
        try { repo.writableDatabase.execSQL("DELETE FROM history"); fail("Deletion allowed") } catch (_: android.database.SQLException) { }
        try { repo.writableDatabase.execSQL("UPDATE history SET body = '{}'"); fail("Update allowed") } catch (_: android.database.SQLException) { }
        assertEquals(1, repo.snapshot().events.size)
    }
    @Test fun reopenPreservesData() {
        val p = create(); repo.close(); repo = PactRepository(context, databaseName) { clock }
        assertEquals(p, repo.snapshot().pacts.single())
    }
    @Test fun draftRetryIsIdempotent() {
        repeat(2) { repo.create("草稿", "标准", start + HOUR_MS, "责任", start + 3 * HOUR_MS, false, 24, "same-draft") }
        assertEquals(1, repo.snapshot().pacts.size)
        assertEquals(1, repo.snapshot().events.size)
    }
    // The supplied production repository no longer exposes resetTestData; its obsolete test was removed.
    @Test fun legacyEventWithoutReasonFieldsStillLoads() {
        val p = create()
        val eventId = UUID.randomUUID().toString()
        val body = org.json.JSONObject().apply {
            put("id", eventId); put("pactId", p.id); put("penaltyId", "")
            put("kind", "fulfilled"); put("title", p.title); put("detail", "手动确认已履约")
            put("actual", clock); put("recorded", clock)
        }
        repo.writableDatabase.execSQL("INSERT INTO history (id, body) VALUES (?, ?)", arrayOf(eventId, body.toString()))
        repo.close(); repo = PactRepository(context, databaseName) { clock }
        val legacy = repo.snapshot().events.last()
        assertFalse(legacy.objective); assertEquals("", legacy.reason)
        val row = projectRecords(repo.snapshot()).single()
        assertEquals("fulfilled", row.category); assertTrue(row.reason.isEmpty())
    }
    @Test fun settlementWindowAndOncePerDay() {
        fun at(day: Int, hour: Int, minute: Int): Long = java.time.ZonedDateTime.of(
            2026, 10, day, hour, minute, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertFalse(shouldShowSettlement(at(15, 22, 29), ""))
        assertTrue(shouldShowSettlement(at(15, 22, 30), ""))
        assertTrue(shouldShowSettlement(at(15, 22, 59), ""))
        assertFalse(shouldShowSettlement(at(15, 23, 0), ""))
        assertFalse(shouldShowSettlement(at(15, 22, 40), settlementDay(at(15, 22, 30))))
        assertTrue(shouldShowSettlement(at(16, 22, 30), settlementDay(at(15, 22, 30))))
    }
    @Test fun customSettlementWindowUsesChosenTimes() {
        fun at(hour: Int, minute: Int): Long = java.time.ZonedDateTime.of(
            2026, 10, 15, hour, minute, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertFalse(shouldShowSettlement(at(18, 14), "", 18 * 60 + 15, 19 * 60))
        assertTrue(shouldShowSettlement(at(18, 15), "", 18 * 60 + 15, 19 * 60))
        assertTrue(shouldShowSettlement(at(18, 59), "", 18 * 60 + 15, 19 * 60))
        assertFalse(shouldShowSettlement(at(19, 0), "", 18 * 60 + 15, 19 * 60))
        assertFalse(shouldShowSettlement(at(22, 30), "", 18 * 60 + 15, 19 * 60))
    }
    @Test fun overnightWindowDoesNotRemindTwiceAcrossMidnight() {
        fun at(day: Int, hour: Int, minute: Int): Long = java.time.ZonedDateTime.of(
            2026, 10, day, hour, minute, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val start = 23 * 60 + 30; val end = 30
        val first = at(15, 23, 30)
        assertFalse(shouldShowSettlement(at(15, 23, 29), "", start, end))
        assertTrue(shouldShowSettlement(first, "", start, end))
        val day = settlementDay(first, start, end)
        assertEquals("2026-10-15", day)
        assertEquals(day, settlementDay(at(16, 0, 10), start, end))
        assertFalse(shouldShowSettlement(at(16, 0, 10), day, start, end))
        assertTrue(shouldShowSettlement(at(16, 0, 10), "", start, end))
        assertFalse(shouldShowSettlement(at(16, 0, 30), "", start, end))
        assertTrue(shouldShowSettlement(at(16, 23, 30), day, start, end))
    }
    @Test fun invalidWindowsNeverTrigger() {
        assertFalse(shouldShowSettlement(clock, "", 100, 100))
        assertFalse(shouldShowSettlement(clock, "", -1, 100))
        assertFalse(shouldShowSettlement(clock, "", 100, 1440))
    }
    @Test fun settlementPreferencesPersistAndValidate() {
        val name = "settlement_test_${UUID.randomUUID()}"
        try {
            val first = SettlementReminderStore(context, name)
            assertEquals(DEFAULT_SETTLEMENT_START, first.start)
            assertEquals(DEFAULT_SETTLEMENT_END, first.end)
            first.updateWindow(8 * 60, 9 * 60)
            first.updateEnabled(false)
            val reopened = SettlementReminderStore(context, name)
            assertEquals(8 * 60, reopened.start); assertEquals(9 * 60, reopened.end)
            assertFalse(reopened.enabled)
            fails { reopened.updateWindow(10, 10) }
            assertEquals(8 * 60, reopened.start); assertEquals(9 * 60, reopened.end)
        } finally { context.deleteSharedPreferences(name) }
    }
    @Test fun oldReminderPreferencesKeepSameDaySuppression() {
        val name = "settlement_legacy_test_${UUID.randomUUID()}"
        try {
            val time = java.time.ZonedDateTime.of(2026, 10, 15, 22, 40, 0, 0,
                java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true).putString("lastDay", "2026-10-15").commit()
            val migrated = SettlementReminderStore(context, name)
            assertEquals(DEFAULT_SETTLEMENT_START, migrated.start)
            assertEquals(DEFAULT_SETTLEMENT_END, migrated.end)
            assertFalse(migrated.isDue(time))
        } finally { context.deleteSharedPreferences(name) }
    }
    @Test fun fulfillmentCanBeWithdrawnAndJudgedAgain() {
        val p = create(); repo.decideTask(p.id, true)
        val event = repo.snapshot().events.single { it.kind == "fulfilled" }
        repo.withdrawOutcome(event.id)
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertTrue(projectRecords(repo.snapshot()).isEmpty())
        assertEquals(0, repo.snapshot().events.count { it.kind == "fulfilled" })
        assertEquals(0, repo.snapshot().events.count { it.kind == "withdrawn" })
        assertEquals("created", repo.snapshot().events.single().kind)
        fails { repo.withdrawOutcome(event.id) }
        repo.decideTask(p.id, false, "重新判定")
        assertEquals("breach", projectRecords(repo.snapshot()).single().category)
    }
    @Test fun withdrawingBreachRemovesOldPenaltyAtomically() {
        val p = create(); repo.decideTask(p.id, false, "误记")
        val first = repo.snapshot().events.single { it.kind == "breach" }
        val penalty = repo.snapshot().responsibilities.single()
        repo.withdrawOutcome(first.id)
        assertEquals("open", repo.snapshot().pacts.single().status)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        fails { repo.decidePenalty(penalty.id, true) }
        fails { repo.decidePenalty(penalty.id, false, "再次操作") }
        repo.decideTask(p.id, false, "重新结算")
        assertEquals(1, repo.snapshot().responsibilities.count { it.status == "open" })
        assertEquals(1, projectRecords(repo.snapshot()).size)
    }
    @Test fun withdrawingCompletedPenaltyRemovesMistakenDecisionHistory() {
        val p = create(); repo.decideTask(p.id, false, "违约")
        val penalty = repo.snapshot().responsibilities.single()
        repo.decidePenalty(penalty.id, true)
        repo.withdrawOutcome(repo.snapshot().events.single { it.kind == "breach" }.id)
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        assertEquals(0, repo.snapshot().events.count { it.kind == "responsibility_done" })
        assertTrue(projectRecords(repo.snapshot()).isEmpty())
    }
    @Test fun lossCannotBeHiddenByWithdrawingItsBreach() {
        val p = create(); repo.decideTask(p.id, false, "违约")
        val penalty = repo.snapshot().responsibilities.single()
        repo.decidePenalty(penalty.id, false, "失信")
        val before = repo.snapshot()
        fails { repo.withdrawOutcome(before.events.single { it.kind == "breach" }.id) }
        fails { repo.withdrawOutcome(before.events.single { it.kind == "lost" }.id) }
        assertEquals(before, repo.snapshot())
        assertFalse(projectRecords(repo.snapshot()).single().withdrawable)
    }
    @Test fun recurringWithdrawalOnlyAffectsChosenOccurrence() {
        val p = create(true); repo.decideTask(p.id, true)
        val first = repo.snapshot().events.last()
        clock += MINUTE_MS; repo.decideTask(p.id, false, "违约")
        repo.withdrawOutcome(first.id)
        assertEquals("breach", projectRecords(repo.snapshot()).single().category)
        assertEquals("open", repo.snapshot().responsibilities.single().status)
        repo.decideTask(p.id, true)
        assertEquals(2, projectRecords(repo.snapshot()).size)
    }
    @Test fun withdrawnRecurringDecisionCanBeRetriedInSameMinute() {
        val p = create(true); repo.decideTask(p.id, false, "误记", true)
        repo.withdrawOutcome(repo.snapshot().events.last().id)
        repo.decideTask(p.id, false, "重新判定", true)
        assertEquals(1, projectRecords(repo.snapshot()).size)
        assertEquals("重新判定", projectRecords(repo.snapshot()).single().reason)
    }
    @Test fun amendmentStoresBothVersionsAndUpdatesTitle() {
        val p = create()
        repo.amend(p.id, "背单词\n完成 20 个", start + 2 * HOUR_MS, "新处罚", start + 4 * HOUR_MS, "计划调整")
        val snapshot = repo.snapshot()
        assertEquals("背单词", snapshot.pacts.single().title)
        assertEquals("背单词\n完成 20 个", pactCommitment(snapshot.pacts.single()))
        val record = projectRecords(snapshot).single()
        assertTrue(record.before.contains("测试承诺"))
        assertTrue(record.before.contains("标准"))
        assertTrue(record.after.contains("背单词"))
        assertTrue(record.after.contains("新处罚"))
        assertEquals("计划调整", record.reason)
    }
    @Test fun withdrawalRollsBackIfRestoringPactFails() {
        val p = create(); repo.decideTask(p.id, false, "违约")
        val before = repo.snapshot()
        repo.writableDatabase.execSQL("CREATE TRIGGER test_block_restore BEFORE UPDATE ON pacts BEGIN SELECT RAISE(ABORT, 'test'); END")
        try {
            try { repo.withdrawOutcome(before.events.single { it.kind == "breach" }.id); fail("Expected rollback") } catch (_: android.database.SQLException) { }
            assertEquals(before, repo.snapshot())
            try { repo.writableDatabase.execSQL("DELETE FROM history"); fail("History protection was lost") } catch (_: android.database.SQLException) { }
        } finally { repo.writableDatabase.execSQL("DROP TRIGGER test_block_restore") }
    }
    @Test fun undoKeepsAmendmentsAndUnrelatedLoss() {
        val first = create(); repo.decideTask(first.id, false, "违约")
        repo.decidePenalty(repo.snapshot().responsibilities.single().id, false, "失信")
        val second = create()
        repo.amend(second.id, "新的承诺", start + HOUR_MS, "处罚", start + 3 * HOUR_MS, "计划变化")
        repo.decideTask(second.id, true)
        repo.withdrawOutcome(repo.snapshot().events.single { it.pactId == second.id && it.kind == "fulfilled" }.id)
        assertEquals(1, repo.snapshot().events.count { it.kind == "lost" })
        assertEquals(1, repo.snapshot().events.count { it.kind == "amended" })
        assertEquals(0, repo.snapshot().events.count { it.kind == "fulfilled" || it.kind == "withdrawn" })
        assertEquals(1, repo.snapshot().responsibilities.size)
        assertEquals("lost", repo.snapshot().responsibilities.single().status)
        assertEquals(setOf("lost", "amended"), projectRecords(repo.snapshot()).map { it.category }.toSet())
    }
    @Test fun notesPersistAndFreezeAtDeadlineAndSurviveBackup() {
        val p = create()
        repo.updateNotes(p.id, "备注")
        assertEquals("备注", repo.snapshot().pacts.single().notes)
        assertTrue(repo.backupJson().contains("备注"))
        clock += HOUR_MS
        fails { repo.updateNotes(p.id, "事后修改") }
        repo.decideTask(p.id, false, "原因")
        assertEquals("备注", projectRecords(repo.snapshot()).single().notes)
    }
    @Test fun oldBackupWithoutNotesStillImports() {
        create()
        val backup = org.json.JSONObject(repo.backupJson())
        backup.getJSONArray("pacts").getJSONObject(0).remove("notes")
        val otherName = "selfpact_test_${UUID.randomUUID()}.db"
        val other = PactRepository(context, otherName) { clock }
        try {
            other.importBackupJson(backup.toString())
            assertEquals("", other.snapshot().pacts.single().notes)
        } finally { other.close(); context.deleteDatabase(otherName) }
    }
    @Test fun reviewSettlementIsAtomicAndIdempotent() {
        val p = create(true)
        val event = ReviewEvent("a", 480, 490, "任务")
        val groups = listOf(listOf(event, event), emptyList(), listOf(event))
        repo.settleReview("2026-11-03", p.id, groups, "未完成")
        repo.settleReview("2026-11-03", p.id, groups, "重复提交")
        assertEquals(2, repo.snapshot().responsibilities.size)
        assertTrue(repo.reviewSettled("2026-11-03"))
    }
    @Test fun failedReviewSettlementDoesNotCommitMarker() {
        fails { repo.settleReview("2026-11-03", "missing", listOf(listOf(ReviewEvent("a",0,5,"a")),emptyList(),emptyList()), "未完成") }
        assertFalse(repo.reviewSettled("2026-11-03"))
    }
    @Test fun noBreachReviewSettlesWithoutPactOrReasonAndCreatesNoPenalty() {
        val emptyPeriods=List(3){emptyList<ReviewEvent>()}
        repo.settleReview("2026-11-14","",emptyPeriods,"")
        repo.settleReview("2026-11-14","",emptyPeriods,"")
        assertTrue(repo.reviewSettled("2026-11-14"))
        assertTrue(repo.snapshot().responsibilities.isEmpty())
        assertTrue(repo.snapshot().pacts.isEmpty())
    }
}
