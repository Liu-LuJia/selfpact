package com.vera.selfpact

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettlementChecklistTest {
    @Test fun savedItemsAreTrimmedDeduplicatedAndBlankItemsRemoved() {
        assertEquals(listOf("时间表", "背单词"),
            normalizeSettlementItems(listOf(" 时间表 ", "", "时间表", "背单词")))
    }

    @Test fun builtInAndExistingNamesCannotBeAddedAgain() {
        assertFalse(canAddSettlementItem(emptyList(), "承诺"))
        assertFalse(canAddSettlementItem(listOf("时间表"), " 时间表 "))
        assertTrue(canAddSettlementItem(listOf("时间表"), "学习金币"))
    }

    @Test fun customItemsHaveLengthAndCountLimits() {
        assertFalse(canAddSettlementItem(emptyList(), "a".repeat(31)))
        assertFalse(canAddSettlementItem((1..20).map(Int::toString), "新的项目"))
    }
}
