package com.vera.selfpact

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.util.UUID

class ReviewSourcePreferencesTest {
    @Test fun changingModePreservesFolderScheduleSnapshotAndMarks() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.startsWith("com.vera.selfpact.apitest"))
        val name="source_preferences_${UUID.randomUUID()}"
        val store=ReviewStore(context,name){false}
        val day=LocalDate.of(2026,11,11)
        try {
            store.save("plan","content://test/plan");store.save("actual","content://test/actual")
            store.setRefreshMinutes(-1);store.setDailyMinute(523)
            val event=ReviewEvent("old-native",480,540,"旧快照")
            val source=object:ReviewDataSource {
                override val track=ReviewTrack.PLAN
                override fun readDay(date:LocalDate)=ReviewSourceDay(date,listOf(event),"备份文件",fallback=true)
            }
            store.importDay(source,day);store.saveDecisions(day,mapOf(event.key to 2))
            for(mode in listOf(ReviewSourceMode.BACKUP,ReviewSourceMode.API,ReviewSourceMode.BACKUP)) {
                store.setPlanSourceMode(mode)
                val reopened=ReviewStore(context,name){false}
                assertEquals(mode,reopened.planSourceMode())
                assertEquals("content://test/plan",reopened.read("plan"))
                assertEquals("content://test/actual",reopened.read("actual"))
                assertEquals(-1,reopened.refreshMinutes());assertEquals(523,reopened.dailyMinute())
                assertEquals(listOf(event),reopened.cached(ReviewTrack.PLAN,day))
                assertEquals(2,reopened.decisions(day)[event.key])
            }
            assertTrue(store.lastAttempt(ReviewTrack.PLAN).contains("回退成功"))
            assertTrue(store.lastAttempt(ReviewTrack.PLAN).contains("实际来源：备份文件"))
            val failure=object:ReviewDataSource {
                override val track=ReviewTrack.PLAN
                override fun readDay(date:LocalDate):ReviewSourceDay=throw SecurityException("授权过期")
            }
            try {store.importDay(failure,day);fail("Expected read failure")}catch(_:SecurityException){}
            assertTrue(store.lastAttempt(ReviewTrack.PLAN).contains("授权过期"))
            assertEquals("备份文件",store.sourceStatus(ReviewTrack.PLAN,day))
            assertEquals(listOf(event),store.cached(ReviewTrack.PLAN,day))
            assertEquals(2,store.decisions(day)[event.key])
        } finally {
            context.deleteSharedPreferences(name)
            java.io.File(context.noBackupFilesDir,"$name-before-timebricks-api-v1.json").delete()
        }
    }
}
