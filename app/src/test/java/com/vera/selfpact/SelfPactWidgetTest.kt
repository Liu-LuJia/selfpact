package com.vera.selfpact

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfPactWidgetTest {
    private fun pact(id: String, due: Long, status: String = "open", recurring: Boolean = false) =
        Pact(id, "承诺$id", "标准$id", due, "责任$id", due + 100, recurring, 24, 0, status)

    @Test fun widgetOnlyShowsOpenContractsAndResponsibilitiesInDeadlineOrder() {
        val snapshot = PactSnapshot(
            pacts = listOf(pact("later", 300), pact("done", 50, "fulfilled"), pact("long", 0, recurring = true)),
            responsibilities = listOf(
                Responsibility("r", "done", "早起", "补做", 100, 0),
                Responsibility("closed", "done", "完成", "完成", 10, 0, "done")
            )
        )
        val rows = widgetItems(snapshot)
        assertEquals(listOf("r", "later", "long"), rows.map { it.id })
        assertEquals(listOf("penalty", "task", "task"), rows.map { it.kind })
        assertEquals("长期", rows.last().subtitle)
    }

    @Test fun widgetUsesTheFirstCommitmentLineAsCompactTitle() {
        val row = widgetItems(PactSnapshot(pacts = listOf(pact("one", 100)))).single()
        assertEquals("承诺one", row.title)
        assertTrue(row.subtitle.startsWith("承诺 · "))
    }

    @Test fun newLongTermPactIncreasesPendingCount() {
        val before = PactSnapshot(pacts = listOf(pact("a", 100), pact("b", 200), pact("c", 300)))
        val after = before.copy(pacts = before.pacts + pact("long", 0, recurring = true))
        assertEquals(3, widgetItems(before).size)
        assertEquals(4, widgetItems(after).size)
    }
}
