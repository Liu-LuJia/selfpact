package com.vera.selfpact
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.util.UUID

class ReviewSnapshotStoreTest {
    @Test fun repeatedImportPreservesHumanMarksAndFailedReadPreservesSnapshot() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="review_test_${UUID.randomUUID()}"
        val store=ReviewStore(context,name)
        val date=LocalDate.of(2026,11,3)
        val event=ReviewEvent("a",480,485,"整理")
        val source=object:ReviewDataSource {
            override val track=ReviewTrack.PLAN
            override fun readDay(date:LocalDate)=ReviewSourceDay(date,listOf(event),"fake")
        }
        try {
            store.importDay(source,date)
            store.saveDecisions(date,mapOf(event.key to 2))
            store.importDay(source,date)
            assertEquals(2,store.decisions(date)[event.key])
            val failed=object:ReviewDataSource {
                override val track=ReviewTrack.PLAN
                override fun readDay(date:LocalDate):ReviewSourceDay=error("incomplete backup")
            }
            try { store.importDay(failed,date);fail("must fail") } catch(_:IllegalStateException) {}
            assertEquals(listOf(event),store.cached(ReviewTrack.PLAN,date))
            assertEquals(2,store.decisions(date)[event.key])
        } finally {context.getSharedPreferences(name,0).edit().clear().commit()}
    }
}
