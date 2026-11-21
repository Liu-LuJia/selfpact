package com.vera.selfpact
import org.junit.Test
import org.junit.Assert.*
import java.time.ZonedDateTime
class DailyReviewTest {
    @Test fun sharedScaleCompressesGapsAndKeepsOrder(){
        val p=listOf(ReviewEvent("a",480,485,"a"),ReviewEvent("b",485,540,"b"),ReviewEvent("c",780,840,"c"))
        val actual=listOf(ReviewEvent("x",480,510,"x"))
        val s=ReviewScale(p,actual)
        p.forEach{assertEquals(64f,s.y(it.end)-s.y(it.start),.01f)}
        assertTrue(s.y(780)-s.y(540)<2)
        (480 until 840).forEach{assertTrue(s.y(it+1)>s.y(it))}
        assertEquals(s.y(485)+(s.y(540)-s.y(485))*25/55,s.y(510),.01f)
    }
    @Test fun periodBoundariesAndDailyCap(){
        val p=listOf(ReviewEvent("a",710,720,"a"),ReviewEvent("b",720,730,"b"),ReviewEvent("c",730,750,"c"),ReviewEvent("d",1070,1090,"d"))
        val groups=reviewPeriods(p,p.associate{it.key to 2})
        assertEquals(listOf(1,3,1),groups.map{it.size})
        assertEquals(3,groups.count{it.isNotEmpty()})
        assertTrue(reviewPeriods(p,emptyMap()).all{it.isEmpty()})
    }
    @Test fun overlappingChecksUseOneUniformColumnAndKeepTheirKeys(){
        val p=listOf(ReviewEvent("a",480,540,"a"),ReviewEvent("b",480,540,"b"),ReviewEvent("c",490,530,"c"))
        val s=ReviewScale(p,emptyList());val checks=s.checkPositions()
        assertEquals(p.map{it.key}.toSet(),checks.keys)
        checks.values.forEach{assertTrue(it-24>=8);assertTrue(it+24<=s.height-8)}
        checks.values.sorted().zipWithNext().forEach{(a,b)->assertEquals(64f,b-a,.001f)}
    }
    @Test fun modifiedPlanDoesNotReuseDecisionKey(){assertNotEquals(ReviewEvent("a",0,5,"a").key,ReviewEvent("a",0,10,"a").key)}
    @Test fun overlapUsesOneTrackAndCyclesShortestFirst() {
        val long=ReviewEvent("long",0,120,"睡觉")
        val short=ReviewEvent("short",30,60,"工作")
        val later=ReviewEvent("later",45,75,"复习")
        val overlap=reviewOverlaps(listOf(long,short,later))
        assertEquals(listOf(30 to 45,45 to 60,60 to 75),overlap.map{it.start to it.end})
        val active=overlap[1].events
        val first=cycleReviewEvent(active,null)
        assertEquals(short.key,first.key)
        val second=cycleReviewEvent(active,first.key)
        assertEquals(later.key,second.key)
        assertEquals(long.key,cycleReviewEvent(active,second.key).key)
        assertEquals(first.key,cycleReviewEvent(active,long.key).key)
        assertTrue(reviewOverlaps(listOf(long)).isEmpty())
    }
    @Test fun overlapGroupHeightIsExactlyOneCardPerPlan() {
        val long=ReviewEvent("long",0,120,"long")
        val short=ReviewEvent("short",30,60,"short")
        val third=ReviewEvent("third",50,90,"third")
        val two=ReviewScale(listOf(long,short),emptyList())
        val three=ReviewScale(listOf(long,short,third),emptyList())
        assertEquals(128f,two.y(120)-two.y(0),.02f)
        assertEquals(192f,three.y(120)-three.y(0),.02f)
        assertTrue(two.y(short.end)-two.y(short.start)>=64f)
        assertTrue(three.y(third.end)-three.y(third.start)>=64f)
        val withActual=ReviewScale(listOf(long,short),listOf(ReviewEvent("x",40,80,"actual")))
        assertEquals(128f,withActual.y(120)-withActual.y(0),.02f)
    }
    @Test fun dailyImportRunsAtSelectedHourOncePerDay() {
        val before=ZonedDateTime.parse("2026-11-04T07:59:00+08:00[Asia/Singapore]")
        val next=nextDailyReviewTime(before,480)
        assertEquals("2026-11-04T08:00+08:00[Asia/Singapore]",next.toString())
        assertEquals("2026-11-05T08:00+08:00[Asia/Singapore]",nextDailyReviewTime(next,480).toString())
        assertEquals("2026-11-05T08:00+08:00[Asia/Singapore]",nextDailyReviewTime(next.plusHours(2),480).toString())
    }
}
