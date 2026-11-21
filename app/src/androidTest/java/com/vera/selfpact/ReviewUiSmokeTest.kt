package com.vera.selfpact

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.isEnabled
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class ReviewUiSmokeTest {
    @get:Rule val compose=createComposeRule()
    private fun seed(date:LocalDate,plans:List<ReviewEvent>,actual:List<ReviewEvent> = emptyList()) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="com.vera.selfpact.apitest")
        val store=ReviewStore(context)
        fun source(track:ReviewTrack,events:List<ReviewEvent>)=object:ReviewDataSource {
            override val track=track
            override fun readDay(date:LocalDate)=ReviewSourceDay(date,events,"UI 测试快照")
        }
        store.importDay(source(ReviewTrack.PLAN,plans),date)
        store.importDay(source(ReviewTrack.ACTUAL,actual),date)
        store.save("plan_transport","backup");store.save("plan","")
        store.save("actual","content://missing.test/tree/none");store.setRefreshMinutes(0)
    }
    private fun awaitIdleRead() {
        compose.waitUntil(10_000) {
            isEnabled().matches(compose.onNodeWithContentDescription("重新读取计划与实际记录").fetchSemanticsNode())
        }
    }
    @Test fun todayButtonReturnsFromAnotherWeekAndPreviewKeepsMarks() {
        val today=LocalDate.now()
        val event=ReviewEvent("today",480,540,"今日计划")
        seed(today,listOf(event))
        seed(today.plusWeeks(1),listOf(ReviewEvent("next",480,540,"下周计划")))
        val store=ReviewStore(InstrumentationRegistry.getInstrumentation().targetContext)
        store.saveDecisions(today,mapOf(event.key to 2))
        compose.setContent {MaterialTheme {DailyReviewScreen(true)}}
        compose.waitUntil(10_000){compose.onAllNodesWithText("今日计划").fetchSemanticsNodes().isNotEmpty()}
        awaitIdleRead()
        compose.onNodeWithContentDescription("下一周").performClick()
        compose.waitUntil(10_000){compose.onAllNodesWithText("下周计划").fetchSemanticsNodes().isNotEmpty()}
        awaitIdleRead()
        compose.onNodeWithContentDescription("回到今日").performClick()
        compose.onNodeWithText("今日计划").assertIsDisplayed()
        awaitIdleRead()
        org.junit.Assert.assertEquals(2,store.decisions(today)[event.key])
    }
    @Test fun balancedVeryTallDayRendersTheShortestActualWithoutOversizedLayout() {
        val today=LocalDate.now()
        val plans=listOf(ReviewEvent("long",0,1000,"长计划"))+
            List(100){ReviewEvent("p:$it",1000+it,1001+it,"短计划 $it")}
        seed(today,plans,listOf(ReviewEvent("tiny",0,1,"最短实际")))
        compose.setContent {MaterialTheme {DailyReviewScreen(true,balanced=true)}}
        compose.waitUntil(10_000){compose.onAllNodesWithText("最短实际").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("最短实际").assertIsDisplayed()
    }
    @Test fun fourTracksAndOverlapsStillRenderWithPreservedFailedReadSnapshot() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="com.vera.selfpact.apitest")
        val store=ReviewStore(context);val date=LocalDate.now()
        val plans=listOf(ReviewEvent("ui-a",480,540,"计划一"),ReviewEvent("ui-b",510,570,"重叠计划"))
        fun source(track:ReviewTrack,events:List<ReviewEvent>)=object:ReviewDataSource {
            override val track=track
            override fun readDay(date:LocalDate)=ReviewSourceDay(date,events,"隔离 UI 测试")
        }
        store.importDay(source(ReviewTrack.PLAN,plans),date)
        store.importDay(source(ReviewTrack.ACTUAL,listOf(ReviewEvent("actual",490,560,"实际测试"))),date)
        store.saveDecisions(date,mapOf(plans[0].key to 1,plans[1].key to 2))
        store.save("plan_transport","backup");store.save("actual","content://missing.test/tree/none")
        compose.setContent {MaterialTheme { DailyReviewScreen(true) }}
        compose.waitForIdle()
        listOf("时间","实际记录","计划日程","履约","计划一","重叠计划","实际测试").forEach{compose.onNodeWithText(it).assertIsDisplayed()}
        val bitmap=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(context.filesDir,"review-ui.png").outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
}
