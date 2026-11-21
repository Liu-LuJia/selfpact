package com.vera.selfpact

import android.database.MatrixCursor
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Fixtures are emitted by the actual TimeBricks eventsOn/API projection, not hand-built events. */
class TimeBricksV2IntegrationTest {
    private val day = LocalDate.of(2026, 11, 12)
    private val fixtures by lazy { JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("provider-fixtures.json").bufferedReader().use { it.readText() }) }
    private fun extras(date:LocalDate?,size:Int,api:Int)=Bundle().apply {
        putString("status","ok");putBoolean("complete",true);putInt("api_version",api);putInt("identity_version",1)
        putString("source_id",TimeBricksIdentity.SOURCE);putString("date",date?.toString())
        putString("time_zone","Asia/Singapore");putString("snapshot_token","a".repeat(64));putInt("row_count",size)
    }
    private fun meta(json:Int,api:Int=1)=MatrixCursor(TimeBricksCursorReader.metaColumns).apply {
        addRow(arrayOf<Any?>(api,1,TimeBricksIdentity.SOURCE,json,TimeBricksIdentity.PERMISSION,"signature_or_user_uri_grant","Asia/Singapore","a".repeat(64),"ok",1))
        setExtras(extras(null,1,api))
    }
    private fun cursor(name:String,offset:Long=0,api:Int=2,edit:((JSONObject)->Unit)?=null):MatrixCursor {
        val d=day.plusDays(offset)
        val data=JSONObject(fixtures.getJSONObject(name).getJSONObject("$d/v$api").toString())
        require(!data.has("error")){data.optString("error")}
        edit?.invoke(data)
        val cols=data.getJSONArray("columns");val rows=data.getJSONArray("rows")
        return MatrixCursor(Array(cols.length()){cols.getString(it)}).apply {
            repeat(rows.length()){i->val r=rows.getJSONArray(i);addRow(Array<Any?>(r.length()){j->r.get(j).takeUnless{it==JSONObject.NULL}})}
            setExtras(extras(d,rows.length(),api))
        }
    }
    private fun read(name:String,offset:Long=0,api:Int=2)=cursor(name,offset,api).use{TimeBricksCursorReader.events(it,day.plusDays(offset),api)}
    private fun reject(block:()->Unit) { try { block();fail("Expected failure") } catch(_:Exception) {} }

    @Test fun internalJsonVersionDoesNotChangeApiCompatibility() {
        listOf(6,7,8,9).forEach{version->meta(version).use{TimeBricksCursorReader.meta(it)}}
        meta(8,2).use{TimeBricksCursorReader.meta(it,apiVersion=2)}
        meta(0).use{reject{TimeBricksCursorReader.meta(it)}}
        meta(8,2).use{reject{TimeBricksCursorReader.meta(it)}}
    }
    @Test fun ordinaryAndMidnightRowsKeepExactlyTheV1Keys() {
        listOf("ordinary","all-day").forEach{assertEquals(read(it,api=1),read(it,api=2))}
        val ordinary=read("ordinary").single()
        assertEquals(ordinary,read("ordinary-in-cross-day").single{it.nativeId=="ordinary"})
    }
    @Test fun startEndAndEmptyDatesMatchTheActualProducer() {
        val head=read("overnight").single();val tail=read("overnight",1).single()
        assertEquals(head.id,tail.id)
        assertEquals(1380 to 1440,head.start to head.end);assertEquals(0 to 420,tail.start to tail.end)
        assertEquals(480,head.duration+tail.duration)
        assertTrue(read("overnight",2,1).isEmpty());assertTrue(read("deleted").isEmpty())
    }
    @Test fun multipleDaysKeepOneIdentityAndDailySegments() {
        val all=(0L..4L).map{read("multi",it).single()}
        assertEquals(1,all.map{it.id}.distinct().size)
        assertEquals(listOf(60,1440,1440,1440,420),all.map{it.duration})
        assertEquals(4800,all.sumOf{it.duration})
    }
    @Test fun modifyingEndOrCategoryRequiresConfirmationOnHeadToo() {
        val old=read("overnight").single()
        listOf("edited","recategorized").forEach { name ->
            val next=read(name).single();assertEquals(old.id,next.id);assertNotEquals(old.key,next.key)
            assertEquals(old.start to old.end,next.start to next.end)
        }
    }
    @Test fun movingEventRetainsIdentityWhileOldDayBecomesEmpty() {
        assertTrue(read("moved").isEmpty())
        val old=read("overnight").single();val moved=read("moved",2).single()
        assertEquals(old.id,moved.id);assertNotEquals(old.key,moved.key)
        assertEquals(moved.id,read("moved",3).single().id)
    }
    @Test fun repeatedInheritedAndImportedOccurrencesStayIndependent() {
        listOf("repeat","template").forEach { name ->
            val first=read(name).single();val next=read(name,1)
            assertEquals(2,next.size);assertEquals(1,next.count{it.id==first.id})
        }
        val first=read("repeat").single();val edited=read("exception").single()
        assertEquals(first.id,edited.id);assertNotEquals(first.key,edited.key)
        assertEquals(read("imported").single().id,read("imported",1).single().id)
    }
    @Test fun sortValidationUsesFullStartNotClippedStart() {
        val tail=read("clipped-sort",1)
        assertEquals(listOf("z-earlier","night"),tail.map{it.nativeId})
        assertTrue(tail.all{it.start==0})
    }
    @Test fun corruptV2EndpointsOriginDurationOrSegmentAreRejected() {
        val values=mapOf("origin_date" to "2026-11-13","start_date" to "2026-11-11","end_date" to "2026-11-15",
            "start_minute" to -1,"end_minute" to 1440,"start_time_ms" to 0,"end_time_ms" to 0,
            "segment_start_minute" to 1,"segment_end_minute" to 400,"duration_minutes" to 10,"is_cross_day" to 0)
        values.forEach { (key,value)->cursor("overnight",1,edit={j->
            val cols=j.getJSONArray("columns");val index=(0 until cols.length()).single{cols.getString(it)==key}
            j.getJSONArray("rows").getJSONArray(0).put(index,value)
        }).use{reject{TimeBricksCursorReader.events(it,day.plusDays(1),2)}} }
    }
    @Test fun v2ExtrasColumnsAndTypesRemainStrict() {
        cursor("overnight").use { c->c.extras.keySet().forEach { key->
            cursor("overnight").use { row->row.setExtras(Bundle(row.extras).apply{remove(key)});reject{TimeBricksCursorReader.events(row,day,2)} }
        } }
        cursor("overnight").use { c->c.setExtras(extras(day,2,2));reject{TimeBricksCursorReader.events(c,day,2)} }
        cursor("overnight").use { c->c.setExtras(extras(day,1,1));reject{TimeBricksCursorReader.events(c,day,2)} }
        cursor("overnight",edit={j->j.getJSONArray("columns").put(21,"unknown")}).use{reject{TimeBricksCursorReader.events(it,day,2)}}
        cursor("overnight",edit={j->j.getJSONArray("rows").getJSONArray(0).put(26,"1")}).use{reject{TimeBricksCursorReader.events(it,day,2)}}
    }
    @Test fun unknownLegacyFullIntervalCannotInheritDailyDecision() {
        val fresh=read("overnight").single()
        val legacy=ReviewEvent(fresh.nativeId,fresh.start,fresh.end,fresh.legacyTitle)
        val marks=mapOf(legacy.key to 2)
        assertNull(migrateReviewMarks(listOf(legacy),listOf(fresh),marks)[fresh.key])
        val ordinary=read("ordinary",api=1).single()
        val old=ReviewEvent(ordinary.nativeId,ordinary.start,ordinary.end,ordinary.legacyTitle)
        assertEquals(2,migrateReviewMarks(listOf(old),listOf(ordinary),mapOf(old.key to 2))[ordinary.key])
        assertEquals(1,migrateReviewMarks(listOf(fresh),listOf(fresh),mapOf(fresh.key to 1))[fresh.key])
    }
}
