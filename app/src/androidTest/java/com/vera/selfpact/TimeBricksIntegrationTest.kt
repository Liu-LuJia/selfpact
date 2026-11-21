package com.vera.selfpact

import android.database.MatrixCursor
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

/** Run only with -Pselfpact.testApplicationId=com.vera.selfpact.apitest. Never clears production data. */
class TimeBricksIntegrationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext.also {
        check(it.packageName.startsWith("com.vera.selfpact.apitest")){"Use the isolated test application ID"}
    }
    private val day=LocalDate.of(2026,11,11)
    private val zone=ZoneId.of("Asia/Singapore")
    private val token="a".repeat(64)
    private fun extras(date:LocalDate?,count:Int)=Bundle().apply {
        putString("status","ok");putBoolean("complete",true);putInt("api_version",1);putInt("identity_version",1)
        putString("source_id",TimeBricksIdentity.SOURCE);putString("date",date?.toString())
        putString("time_zone",zone.id);putString("snapshot_token",token);putInt("row_count",count)
    }
    private fun row(native:String="e",start:Int=480,end:Int=540,category:String="c")=arrayOf<Any?>(
        0L,TimeBricksIdentity.SOURCE,TimeBricksIdentity.instance(day,"event:$native"),"event:$native",native,null,"dated",day.toString(),
        TimeBricksIdentity.timestamp(day,start,zone),TimeBricksIdentity.timestamp(day,end,zone),zone.id,start,end,"工作",category,"工作",null,null,-1,null,0)
    private fun cursor(rows:List<Array<Any?>> = listOf(row()),extra:Bundle=extras(day,rows.size))=MatrixCursor(TimeBricksCursorReader.eventColumns).apply {
        rows.forEach{addRow(it)};setExtras(extra)
    }
    private fun reject(block:()->Unit) {try{block();fail("Expected failure, not empty success")}catch(e:Exception){}}
    private fun event(id:String="e",start:Int=480,end:Int=540)=JSONObject().put("id",id).put("start",start).put("end",end).put("categoryId","c").put("childId","")
    private fun fixture(version:Int=6):JSONObject=JSONObject().put("version",version)
        .put("categories",JSONArray().put(JSONObject().put("id","c").put("name","工作").put("color",-1).put("archived",false).put("children",JSONArray())))
        .put("days",JSONArray().put(JSONObject().put("day",day.toEpochDay()).put("events",JSONArray().put(event()))))
        .put("templates",JSONArray()).put("defaultHistory",JSONArray()).put("repeatRules",JSONArray()).put("repeatExceptions",JSONArray()).put("categoryPauses",JSONArray())
        .put("settings",JSONObject().put("mainRows",1).put("childRows",1).put("darkTheme",false).put("themeMode","system").put("themeHex","527F93")
            .put("fontScale",1.0).put("spacingScale",1.0).put("cornerDp",16.0).put("eventOpacity",1.0).put("recentColors",JSONArray()))
    private fun read(root:JSONObject,date:LocalDate=day)=TimeBricksBackupCodec.read(root.toString().toByteArray(),date,zone).events
    private fun source(events:List<ReviewEvent>,fallback:Boolean=false,generatedAt:Long=0)=object:ReviewDataSource {
        override val track=ReviewTrack.PLAN
        override fun readDay(date:LocalDate)=ReviewSourceDay(date,events,"test",fallback,generatedAt)
    }
    private val failed get()=object:ReviewDataSource {
        override val track=ReviewTrack.PLAN
        override fun readDay(date:LocalDate):ReviewSourceDay=throw SecurityException("expired")
    }
    private fun withStore(body:(ReviewStore)->Unit) {
        val name="api_test_${UUID.randomUUID()}";val store=ReviewStore(context,name){false}
        try{body(store)}finally{context.deleteSharedPreferences(name);java.io.File(context.noBackupFilesDir,"$name-before-timebricks-api-v1.json").delete()}
    }
    @Test fun validMetaAndCursor() {
        MatrixCursor(TimeBricksCursorReader.metaColumns).apply {
            addRow(arrayOf(1,1,TimeBricksIdentity.SOURCE,6,TimeBricksIdentity.PERMISSION,"signature_or_user_uri_grant",zone.id,token,"ok",1));setExtras(extras(null,1))
        }.use{TimeBricksCursorReader.meta(it)}
        cursor().use{assertEquals(read(fixture()),TimeBricksCursorReader.events(it,day))}
    }
    @Test fun allExtrasRequiredAndStrictlyTyped() {
        extras(day,1).keySet().forEach { key ->
            cursor(extra=extras(day,1).apply{remove(key)}).use{reject{TimeBricksCursorReader.events(it,day)}}
        }
        listOf("api_version","identity_version","row_count").forEach{key->cursor(extra=extras(day,1).apply{putString(key,"1")}).use{reject{TimeBricksCursorReader.events(it,day)}}}
        cursor(extra=extras(day,1).apply{putBoolean("complete",false)}).use{reject{TimeBricksCursorReader.events(it,day)}}
        cursor(extra=extras(day,1).apply{putInt("api_version",2)}).use{reject{TimeBricksCursorReader.events(it,day)}}
    }
    @Test fun invalidColumnsTypesDatesTimesAndIdsRejected() {
        val changes=mapOf(0 to 8L,1 to "wrong",2 to "tb1-"+"f".repeat(64),3 to "event:other",4 to "",6 to "unknown",7 to "2026-11-12",8 to 1L,9 to 1L,
            10 to "UTC",11 to "480",12 to 480,13 to "wrong",14 to "",16 to "child-without-name",18 to Long.MAX_VALUE,19 to "invented note",20 to 2)
        changes.forEach{(index,value)->cursor(listOf(row().apply{this[index]=value})).use{reject{TimeBricksCursorReader.events(it,day)}}}
        TimeBricksCursorReader.eventColumns.indices.forEach { i ->
            if(i !in listOf(5,16,17,19))cursor(listOf(row().apply{this[i]=null})).use{reject{TimeBricksCursorReader.events(it,day)}}
        }
        MatrixCursor(arrayOf("_id")).use{reject{TimeBricksCursorReader.events(it,day)}}
    }
    @Test fun emptySuccessDistinctFromPartialAndDuplicate() {
        cursor(emptyList()).use{assertTrue(TimeBricksCursorReader.events(it,day).isEmpty())}
        cursor(emptyList(),extras(day,1)).use{reject{TimeBricksCursorReader.events(it,day)}}
        cursor(listOf(row(),row().apply{this[0]=1L})).use{reject{TimeBricksCursorReader.events(it,day)}}
    }
    @Test fun stableIdentityAcrossTransportAndContentChanges() {
        val old=read(fixture()).single();val root=fixture()
        root.getJSONArray("days").getJSONObject(0).getJSONArray("events").getJSONObject(0).put("start",490)
        val new=read(root).single();assertEquals(old.id,new.id);assertNotEquals(old.key,new.key)
        val movedCategory=new.copy(categoryId="other",contentIdentity=TimeBricksIdentity.hash("other",""))
        assertNotEquals(new.key,movedCategory.key)
        assertNotEquals(TimeBricksIdentity.instance(day,"event:e"),TimeBricksIdentity.instance(day.plusDays(1),"event:e"))
    }
    @Test fun templatesFrozenV5V6AndIndependentBlankDay() {
        val root=fixture(5);val item=event("item")
        val template=JSONObject().put("id","t").put("name","默认").put("revision",1).put("archived",false).put("events",JSONArray().put(item))
        root.put("templates",JSONArray().put(template)).put("defaultHistory",JSONArray().put(JSONObject().put("fromDay",day.minusDays(1).toEpochDay())
            .put("templateId","t").put("name","默认").put("revision",1).put("events",JSONArray().put(item))))
        root.put("days",JSONArray());val inherited=read(root).single()
        val native=TimeBricksIdentity.nativeTemplate(day.toEpochDay(),"t",1,"item")
        root.put("days",JSONArray().put(JSONObject().put("day",day.toEpochDay()).put("events",JSONArray().put(event(native)))))
        assertEquals(inherited.id,read(root).single().id)
        root.put("version",6);root.getJSONArray("days").getJSONObject(0).getJSONArray("events").getJSONObject(0).put("scheduleIdentity",TimeBricksIdentity.template("t","item"))
        assertEquals(inherited.id,read(root).single().id)
        root.getJSONArray("days").getJSONObject(0).put("events",JSONArray());assertTrue(read(root).isEmpty())
        assertTrue(read(root,day.plusDays(1)).isNotEmpty())
    }
    @Test fun repeatsOverridesCancellationPauseAndCategoryIntervals() {
        val root=fixture();root.put("days",JSONArray())
        val version=JSONObject().put("fromDay",day.minusDays(2).toEpochDay()).put("revision",1).put("name","重复").put("removed",false)
            .put("events",JSONArray().put(event("rule-item-r"))).put("startDay",day.minusDays(2).toEpochDay()).put("endDay",JSONObject.NULL)
            .put("weekdays",JSONArray().put(day.dayOfWeek.value)).put("status","active")
        root.put("repeatRules",JSONArray().put(JSONObject().put("id","r").put("versions",JSONArray().put(version))))
        val initial=read(root).single()
        val ex=JSONObject().put("ruleId","r").put("day",day.toEpochDay()).put("replacement",JSONArray().put(event(TimeBricksIdentity.nativeRepeat("r",day.toEpochDay()),600,660)))
        root.put("repeatExceptions",JSONArray().put(ex));version.put("weekdays",JSONArray().put(day.plusDays(1).dayOfWeek.value))
        val changed=read(root).single();assertEquals(initial.id,changed.id);assertNotEquals(initial.key,changed.key)
        version.put("status","paused");assertTrue(read(root).isEmpty());version.put("status","active")
        ex.put("replacement",JSONObject.NULL);assertTrue(read(root).isEmpty())
        ex.put("replacement",JSONArray().put(event(TimeBricksIdentity.nativeRepeat("r",day.toEpochDay()),600,660)))
        root.getJSONArray("categories").getJSONObject(0).put("archived",true)
        root.put("categoryPauses",JSONArray().put(JSONObject().put("parentId","c").put("childId",JSONObject.NULL).put("fromDay",day.toEpochDay()).put("untilDay",JSONObject.NULL)))
        assertTrue(read(root).isEmpty())
    }
    @Test fun corruptJsonAndMissingReferencesNeverMeanEmpty() {
        listOf("{\"version\":6,\"version\":6}",fixture().toString()+"garbage",fixture().toString().replace("\"start\":480","\"start\":480.5")).forEach {
            reject{TimeBricksBackupCodec.read(it.toByteArray(),day,zone)}
        }
        val root=fixture();root.put("categories",JSONArray());reject{read(root,day.plusDays(1))}
        reject{read(fixture().put("version",7))}
    }
    @Test fun zipManifestDigestAndEnvelopeValidated() {
        val payload=JSONObject().put("format","com.vera.timebricks.backup").put("backupVersion",1).put("generatedAt","2026-11-11T00:00:00Z")
            .put("generator","test").put("data",fixture()).toString().toByteArray()
        val sha=java.security.MessageDigest.getInstance("SHA-256").digest(payload).joinToString(""){"%02x".format(it.toInt() and 255)}
        fun zip(hash:String):ByteArray=ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"));z.write(JSONObject().put("format","com.vera.timebricks.autobackup").put("version",1)
                .put("createdAt","2026-11-11T00:00:00Z").put("payload","backup.json").put("sha256",hash).toString().toByteArray());z.closeEntry()
            z.putNextEntry(ZipEntry("backup.json"));z.write(payload);z.closeEntry()
        }}.toByteArray()
        assertEquals(read(fixture()),TimeBricksBackupCodec.read(zip(sha),day,zone).events)
        reject{TimeBricksBackupCodec.read(zip("0".repeat(64)),day,zone)}
    }
    @Test fun legacyMarksMigrateOnlyExactIdentityAndContent()=withStore { store ->
        val fresh=read(fixture()).single();val legacy=ReviewEvent(fresh.nativeId,fresh.start,fresh.end,fresh.legacyTitle)
        store.importDay(source(listOf(legacy)),day);store.saveDecisions(day,mapOf(legacy.key to 2))
        store.importDay(source(listOf(fresh)),day);assertEquals(2,store.decisions(day)[fresh.key]);assertEquals(2,store.decisions(day)[legacy.key])
        val changed=fresh.copy(start=490);store.importDay(source(listOf(changed)),day);assertNull(store.decisions(day)[changed.key])
        assertFalse(migrateReviewMarks(listOf(legacy.copy(id="other")),listOf(fresh),mapOf(legacy.key to 1)).containsKey(fresh.key))
    }
    @Test fun apiFailureAndStaleBackupCannotOverwriteSnapshot()=withStore { store ->
        val events=read(fixture());store.importDay(source(events),day);store.saveDecisions(day,mapOf(events.single().key to 1))
        reject{store.importDay(failed,day)}
        reject{store.importDay(ApiFirstReviewDataSource(failed,source(emptyList())),day)}
        assertEquals(events,store.cached(ReviewTrack.PLAN,day));assertEquals(1,store.decisions(day)[events.single().key])
        store.importDay(source(emptyList()),day);assertTrue(store.cached(ReviewTrack.PLAN,day).isEmpty())
    }
    @Test fun apiFirstNeverMergesOrQueriesBackupOnSuccess() {
        val events=read(fixture());val bomb=object:ReviewDataSource {
            override val track=ReviewTrack.PLAN
            override fun readDay(date:LocalDate):ReviewSourceDay=error("backup must not be queried")
        }
        assertEquals(events,ApiFirstReviewDataSource(source(events),bomb).readDay(day).events)
        assertTrue(ApiFirstReviewDataSource(source(emptyList()),bomb).readDay(day).events.isEmpty())
        assertTrue(ApiFirstReviewDataSource(failed,source(events)).readDay(day).fallback)
    }
    @Test fun settlementDuringReadBlocksCommit() {
        val name="api_test_${UUID.randomUUID()}";var settled=false;val store=ReviewStore(context,name){settled}
        try {
            val events=read(fixture());store.importDay(source(events),day)
            val racing=object:ReviewDataSource {override val track=ReviewTrack.PLAN
                override fun readDay(date:LocalDate):ReviewSourceDay {settled=true;return ReviewSourceDay(date,emptyList(),"late")}}
            assertEquals(events,store.importDay(racing,day));assertEquals(events,store.cached(ReviewTrack.PLAN,day))
            assertEquals(events,store.importDay(failed,day));reject{store.saveDecisions(day,emptyMap())}
        }finally{context.deleteSharedPreferences(name);java.io.File(context.noBackupFilesDir,"$name-before-timebricks-api-v1.json").delete()}
    }
    @Test fun liveProviderMatchesReadOnlyBackup() {
        val args=InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.getString("live")=="true")
        assertTrue(TimeBricksApiDataSource.available(context))
        val file=java.io.File(context.filesDir,"live-timebricks.json")
        val date=LocalDate.now()
        val expected=TimeBricksBackupCodec.read(file.readBytes(),date,ZoneId.systemDefault()).events
        val actual=TimeBricksApiDataSource(context).readDay(date).events
        assertEquals(expected,actual)
        android.util.Log.i("SelfPactApiTest","Live date=$date rows=${actual.size}; API matches committed TimeBricks eventsOn source")
    }
    @Test fun isolatedProviderReadsCommittedChanges() {
        val args=InstrumentationRegistry.getArguments()
        val case=args.getString("providerCase")
        org.junit.Assume.assumeTrue(case!=null)
        val expected=TimeBricksBackupCodec.read(java.io.File(context.filesDir,"provider-fixture.json").readBytes(),day,ZoneId.systemDefault()).events
        val api=TimeBricksApiDataSource(context.contentResolver,"com.vera.timebricks.scheduleapitest.schedule")
        val actual=api.readDay(day).events
        assertEquals(expected,actual)
        assertEquals(args.getString("expectedCount")!!.toInt(),actual.size)
        val store=ReviewStore(context,"isolated_provider_cases"){false}
        if(case=="initial") {
            val e=actual.single();val old=ReviewEvent(e.nativeId,e.start,e.end,e.legacyTitle)
            store.importDay(source(listOf(old)),day);store.saveDecisions(day,mapOf(old.key to 2))
        }
        store.importDay(api,day)
        assertEquals(actual,store.cached(ReviewTrack.PLAN,day))
        if(case=="initial")assertEquals(2,store.decisions(day)[actual.single().key])
        if(case=="changed")assertNull(store.decisions(day)[actual.single().key])
        android.util.Log.i("SelfPactApiTest","Isolated provider case=$case rows=${actual.size}")
    }
}
