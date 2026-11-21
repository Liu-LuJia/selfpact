package com.vera.selfpact

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReviewScaleBalancedTest {
    private val plans=listOf(ReviewEvent("a",480,540,"计划 A"),ReviewEvent("b",540,720,"计划 B"),
        ReviewEvent("c",780,840,"计划 C"))

    @Test fun veryTallBalancedDayOnlyMeasuresVisibleSlices() {
        val p=listOf(ReviewEvent("sleep",0,1000,"长计划"))+
            List(100){ReviewEvent("short:$it",1000+it,1001+it,"短计划")}
        val scale=ReviewScale(p,listOf(ReviewEvent("one-minute",1,2,"一分钟")),32f)
        assertTrue(scale.height>1_000_000f)
        assertEquals(ReviewViewportSlice(0f,600f),reviewViewportSlice(-100_000f,2_000_000f,600f))
        assertEquals(ReviewViewportSlice(500f,100f),reviewViewportSlice(500f,2000f,600f))
        assertNull(reviewViewportSlice(-100f,50f,600f))
        assertNull(reviewViewportSlice(600f,50f,600f))
        assertNull(reviewViewportSlice(0f,0f,600f))
    }

    @Test fun shortestActualGetsOneLineAndAllPlansStretchEqually() {
        val actual=listOf(ReviewEvent("x",541,542,"一分钟"),ReviewEvent("y",600,650,"较长记录"))
        val scale=ReviewScale(plans,actual,28f)
        actual.forEach{assertTrue(scale.y(it.end)-scale.y(it.start)>=27.99f)}
        val heights=plans.map{scale.y(it.end)-scale.y(it.start)}
        heights.forEach{assertEquals(heights.first(),it,.01f)}
        assertTrue(heights.first()>64f)
    }

    @Test fun stretchKeepsSharedTimeAlignmentAndRelativeGeometry() {
        val actual=listOf(ReviewEvent("x",539,541,"跨计划边界"),ReviewEvent("y",850,851,"计划之外"))
        val original=ReviewScale(plans,actual)
        val stretched=ReviewScale(plans,actual,40f)
        val factor=(stretched.height-16)/(original.height-16)
        original.points.forEach{assertEquals((original.y(it)-8)*factor,stretched.y(it)-8,.01f)}
        original.points.zipWithNext().forEach{(a,b)->assertTrue(stretched.y(b)>stretched.y(a))}
        assertEquals(plans.map{it.key}.toSet(),stretched.checkPositions().keys)
    }

    @Test fun eachDayChoosesItsOwnScaleAndTurningOffRestoresCompactLayout() {
        val short=listOf(ReviewEvent("x",541,542,"短"))
        val long=listOf(ReviewEvent("x",540,720,"长"))
        val normal=ReviewScale(plans,short)
        assertEquals(64f,normal.y(720)-normal.y(540),.001f)
        assertTrue(ReviewScale(plans,short,28f).height>ReviewScale(plans,long,28f).height)
        val off=ReviewScale(plans,short,0f)
        normal.points.forEach{assertEquals(normal.y(it),off.y(it),0f)}
    }

    @Test fun noActualDoesNotStretchAndActualOnlyDaysRemainLegible() {
        assertEquals(ReviewScale(plans,emptyList()).height,ReviewScale(plans,emptyList(),28f).height,0f)
        val events=listOf(ReviewEvent("a",0,1,"一"),ReviewEvent("b",3,4,"二"))
        val actualOnly=ReviewScale(emptyList(),events,28f)
        events.forEach{assertEquals(28f,actualOnly.y(it.end)-actualOnly.y(it.start),.001f)}
        assertTrue(actualOnly.checkPositions().isEmpty())
        assertTrue(ReviewScale(emptyList(),emptyList(),28f).height.isFinite())
    }

    @Test fun duplicateTimesHaveStableOrderAndUniformSpacingAfterStretch() {
        val repeated=listOf(ReviewEvent("z",480,540,"重复"),ReviewEvent("a",480,540,"重复"),
            ReviewEvent("n",490,510,"嵌套"),ReviewEvent("later",600,660,"稍后"))
        val actual=listOf(ReviewEvent("x",501,502,"实际"))
        val scale=ReviewScale(repeated,actual,32f)
        val marks=scale.checkPositions()
        assertEquals(marks,ReviewScale(repeated.reversed(),actual,32f).checkPositions())
        val centers=marks.values.sorted()
        val gap=centers[1]-centers[0]
        centers.zipWithNext().forEach{(a,b)->assertEquals(gap,b-a,.01f)}
        assertTrue(gap>=48f)
    }

    @Test(timeout=10000) fun randomBalancedDaysRemainFiniteUniformAndReadable() {
        val random=Random(164)
        repeat(500) {
            val p=List(random.nextInt(1,35)){i->
                val start=random.nextInt(1440)
                ReviewEvent("p:$i",start,random.nextInt(start+1,1441),"计划")
            }
            val a=List(random.nextInt(1,25)){i->
                val start=random.nextInt(1440)
                ReviewEvent("a:$i",start,random.nextInt(start+1,1441),"实际")
            }
            val scale=ReviewScale(p,a,32f)
            assertTrue(scale.height.isFinite())
            a.forEach{assertTrue(scale.y(it.end)-scale.y(it.start)>=31.95f)}
            val centers=scale.checkPositions().values.sorted()
            if(centers.size>1)centers.zipWithNext().forEach{(x,y)->
                assertEquals(centers[1]-centers[0],y-x,.05f)
                assertTrue(y-x>=48f)
            }
        }
    }
}
