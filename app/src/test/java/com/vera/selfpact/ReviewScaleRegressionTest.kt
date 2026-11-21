package com.vera.selfpact

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReviewScaleRegressionTest {
    private fun assertLayout(plans: List<ReviewEvent>, actual: List<ReviewEvent> = emptyList()) {
        val scale = ReviewScale(plans, actual)
        val positions = scale.checkPositions()
        assertEquals(plans.map { it.key }.toSet(), positions.keys)
        assertTrue(positions.values.all { it.isFinite() })
        positions.values.sorted().zipWithNext().forEach { (a, b) ->
            assertTrue("Check centers collide: $a, $b", b - a >= 48f)
        }
        assertEquals(positions, scale.checkPositions())
    }

    @Test(timeout = 2000) fun fractionalOverlapDoesNotLoopAtRounded48DpBoundary() {
        // In the old loop: 99.69358f + 48f == 147.69357f, but their difference
        // is 47.999992f. Retrying the same addition never advances the center.
        assertLayout(listOf(
            ReviewEvent("a", 635, 750, "10:35–12:30"),
            ReviewEvent("b", 480, 740, "08:00–12:20"),
            ReviewEvent("c", 640, 745, "10:40–12:25")
        ))
    }

    @Test(timeout = 10000) fun randomizedOverlapsIncludingActualSplitsTerminateAndKeepSpacing() {
        val random = Random(137)
        repeat(1000) { day ->
            val plans = List(random.nextInt(1, 35)) { i ->
                val start = random.nextInt(0, 1440)
                ReviewEvent("$day:$i", start, random.nextInt(start + 1, 1441), "计划")
            }
            val actual = List(8) { i ->
                val start = random.nextInt(0, 1440)
                ReviewEvent("actual:$i", start, random.nextInt(start + 1, 1441), "实际")
            }
            assertLayout(plans, actual)
        }
    }

    @Test(timeout = 5000) fun denseIdenticalAndNestedOverlapsTerminate() {
        assertLayout(List(500) { ReviewEvent("same:$it", 0, 1440, "全天") })
        assertLayout(List(250) { ReviewEvent("nested:$it", it, 1440 - it, "嵌套") })
        assertLayout(emptyList())
        assertLayout(listOf(ReviewEvent("single", 0, 390, "跨日当天片段")))
    }
}
