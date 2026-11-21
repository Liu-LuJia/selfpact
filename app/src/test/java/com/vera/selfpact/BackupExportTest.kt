package com.vera.selfpact

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupExportTest {
    private fun pact(id: String, recurring: Boolean = true) =
        Pact(id, "承诺$id", "承诺$id", 100, "责任$id", 200, recurring, 24, 0)
    private fun event(id: String, pactId: String, kind: String, recorded: Long, reason: String = "") =
        PactEvent(id, pactId, "", kind, "承诺$pactId", reason, recorded, recorded, reason = reason)

    @Test fun exportFiltersCategoriesAndUsesOldestFirst() {
        val snapshot = PactSnapshot(
            pacts = listOf(pact("a"), pact("b")),
            events = listOf(event("later", "a", "rule_fulfilled", 200), event("early", "b", "breach", 100, "迟到了"))
        )
        val text = formatRecordExport(snapshot, setOf("fulfilled", "breach"), false)
        assertTrue(text.indexOf("违约") < text.indexOf("履约"))
        assertTrue(text.contains("原因：迟到了"))
    }

    @Test fun exportCanExcludeFulfilledRecords() {
        val snapshot = PactSnapshot(listOf(pact("a")), events = listOf(event("done", "a", "rule_fulfilled", 100)))
        val text = formatRecordExport(snapshot, setOf("lost"), true)
        assertFalse(text.contains("履约"))
        assertTrue(text.contains("没有符合筛选条件的记录"))
    }

    @Test fun markdownContainsReadableRecordFields() {
        val snapshot = PactSnapshot(listOf(pact("a")), events = listOf(event("done", "a", "rule_fulfilled", 100)))
        val text = formatRecordExport(snapshot, setOf("fulfilled"), true)
        assertTrue(text.startsWith("# 自约记录"))
        assertTrue(text.contains("**承诺：** 承诺a"))
    }
}
