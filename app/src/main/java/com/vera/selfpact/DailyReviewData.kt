package com.vera.selfpact
import java.time.LocalDate
import java.time.ZonedDateTime

/** Stable domain model. Minutes are clipped to the requested local day, [start, end). */
internal data class ReviewEvent(val id:String,val start:Int,val end:Int,val title:String,val note:String="",
    val sourceId:String="",val nativeId:String="",val categoryId:String="",val subcategoryId:String="",
    val contentIdentity:String="",val legacyTitle:String="") {
    val key get() = "$id:$start:$end:$title" + if(contentIdentity.isEmpty()) "" else ":$contentIdentity"
    val duration get() = end-start
}
internal fun reviewTime(m:Int)="%02d:%02d".format(m/60,m%60)
internal fun nextDailyReviewTime(now:ZonedDateTime,minute:Int):ZonedDateTime {
    require(minute in 0..1439)
    var next=now.toLocalDate().atStartOfDay(now.zone).plusMinutes(minute.toLong())
    if(!next.isAfter(now))next=next.plusDays(1)
    return next
}
internal fun reviewPeriods(events:List<ReviewEvent>, marks:Map<String,Int>) = listOf(0 to 720,720 to 1080,1080 to 1440).map { (s,e)->events.filter{it.start<e&&it.end>s&&marks[it.key]==2} }
/** A shared time interval occupied by two or more events; never creates extra columns. */
internal data class ReviewOverlap(val start:Int,val end:Int,val events:List<ReviewEvent>)
internal fun reviewOverlaps(events:List<ReviewEvent>):List<ReviewOverlap> {
    val points=events.flatMap{listOf(it.start,it.end)}.distinct().sorted()
    return points.zipWithNext().mapNotNull{(start,end)->
        val active=events.filter{it.start<end&&it.end>start}
        if(active.size>1) ReviewOverlap(start,end,active) else null
    }
}
/** First tap picks the shortest event; subsequent taps rotate through all overlapping events. */
internal fun cycleReviewEvent(events:List<ReviewEvent>,selectedKey:String?):ReviewEvent {
    require(events.isNotEmpty())
    val sorted=events.sortedWith(compareBy<ReviewEvent>({it.duration},{it.start},{it.key}))
    val current=sorted.indexOfFirst{it.key==selectedKey}
    return sorted[if(current<0)0 else (current+1)%sorted.size]
}
internal class ReviewScale(val plans:List<ReviewEvent>,actual:List<ReviewEvent>, minimumActualHeight:Float=0f) {
    val points=(plans+actual).flatMap{listOf(it.start,it.end)}.distinct().sorted()
    val heights=mutableListOf(8f)
    init {
        points.zipWithNext().forEach { (s,e) ->
            val active=plans.filter{it.start<=s&&it.end>=e}
            // Each plan contributes exactly 64dp across its lifetime. Therefore
            // a connected group of N overlapping plans occupies exactly N*64dp,
            // including partially overlapping and very short events.
            val delta=if(active.isNotEmpty())
                active.sumOf{64.0*(e-s)/it.duration}.toFloat()
            else if(actual.any{it.start<=s&&it.end>=e})12f else 1f
            heights.add(heights.last()+delta)
        }
        // Stretch the shared axis once, rather than stretching individual actual
        // records (which would destroy alignment and equal-height plan contributions).
        val shortest=actual.filter{it.end>it.start}.minOfOrNull{y(it.end)-y(it.start)}
        if(minimumActualHeight.isFinite() && minimumActualHeight>0f && shortest!=null && shortest>0f) {
            val factor=maxOf(1f,minimumActualHeight/shortest)
            for(i in heights.indices)heights[i]=8f+(heights[i]-8f)*factor
        }
    }
    fun y(t:Int):Float {
        if(points.isEmpty())return 0f
        val found=points.binarySearch(t)
        val i=if(found>=0)found else -found-1
        return when {
            i==0->heights[0]
            i>=points.size->heights.last()
            else->heights[i-1]+(heights[i]-heights[i-1])*(t-points[i-1])/(points[i]-points[i-1])
        }
    }
    fun checkPositions():Map<String,Float> {
        if(plans.isEmpty())return emptyMap()
        // One uniform column, including repeated/overlapping plans. Stable event
        // keys keep each button attached to its decision, regardless of its position.
        val step=(heights.last()-8f)/plans.size
        return plans.sortedWith(compareBy<ReviewEvent>({it.start},{it.end},{it.key}))
            .mapIndexed{index,event->event.key to (8f+(index+.5f)*step)}.toMap()
    }
    val height get()=heights.last()+8f
}

/** Only the visible part is measured; the complete interval still owns its time and identity. */
internal data class ReviewViewportSlice(val top:Float,val height:Float)
internal fun reviewViewportSlice(top:Float,height:Float,viewport:Float):ReviewViewportSlice? {
    val start=maxOf(0f,top)
    val end=minOf(viewport,top+height)
    return if(end>start)ReviewViewportSlice(start,end-start) else null
}

internal enum class ReviewTrack(val storageKey:String) { PLAN("plan"), ACTUAL("actual") }
internal data class ReviewSourceDay(val date:LocalDate,val events:List<ReviewEvent>,val sourceLabel:String,val fallback:Boolean=false,val generatedAt:Long=0L)
/** Implementations run on Dispatchers.IO. API, ZIP and future adapters implement this same contract.
 * IDs must remain stable across reads and match the backup adapter's source IDs.
 * A successful empty list is distinct from a read failure, which must throw.
 */
internal interface ReviewDataSource {
    val track: ReviewTrack
    fun readDay(date:LocalDate): ReviewSourceDay
}
