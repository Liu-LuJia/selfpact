package com.vera.selfpact

import android.content.ContentResolver
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import java.time.LocalDate
import java.time.ZoneId

/** A failed/partial cursor always throws. No cached or fabricated empty result is returned. */
internal class TimeBricksApiDataSource(private val resolver:ContentResolver,private val authority:String=TimeBricksIdentity.AUTHORITY):ReviewDataSource {
    constructor(context:Context):this(context.contentResolver)
    override val track=ReviewTrack.PLAN
    override fun readDay(date:LocalDate):ReviewSourceDay {
        require(date.year in 1..9998){"API 日期必须在 0001–9998 年"}
        try {
            // Keep the v1 permission/path for old providers and ordinary days.
            // Negotiate v2 ONLY after its explicit capability error, never after corrupt data.
            try { return readVersion(date,1) }
            catch(e:android.database.SQLException) {
                if(e.message!="TB_REQUIRES_API_V2")throw e
                return readVersion(date,2)
            }
        } catch(e:SecurityException) {
            throw SecurityException("时间积木读取权限未授予或已失效，请在核对来源中点击授权",e)
        }
    }
    private fun readVersion(date:LocalDate,version:Int):ReviewSourceDay {
        resolver.query(Uri.parse("content://${authority}/v$version/meta"),null,null,null,null)
            .let{requireNotNull(it){"时间积木未返回 meta"}}.use {
                TimeBricksCursorReader.meta(it,authority.removeSuffix(".schedule")+".permission.READ_SCHEDULE",version)
            }
        // meta/events are separate committed snapshots; their tokens need NOT be equal.
        val uri=Uri.parse("content://${authority}/v$version/events").buildUpon()
            .appendQueryParameter("date",date.toString()).build()
        val events=resolver.query(uri,null,null,null,null).let{requireNotNull(it){"时间积木未返回日程"}}
            .use{TimeBricksCursorReader.events(it,date,version)}
        return ReviewSourceDay(date,events,if(version==1)"时间积木本地 API" else "时间积木本地 API v2")
    }
    companion object {
        fun authorizationIntent()=Intent().setComponent(ComponentName(TimeBricksIdentity.SOURCE,
            "${TimeBricksIdentity.SOURCE}.ScheduleAccessActivity"))
        fun available(context:Context)=context.packageManager.resolveContentProvider(TimeBricksIdentity.AUTHORITY,0)!=null
    }
}

internal object TimeBricksCursorReader {
    val metaColumns=arrayOf("api_version","identity_version","source_id","data_json_version","read_permission",
        "access_mode","time_zone","snapshot_token","status","read_only")
    val eventColumns=arrayOf("_id","source_id","event_instance_id","source_event_id","native_event_id","repeat_rule_id",
        "source_kind","date","start_time_ms","end_time_ms","time_zone","start_minute","end_minute","title",
        "category_id","category_name","subcategory_id","subcategory_name","color_argb","notes","is_override")
    val eventColumnsV2=eventColumns+arrayOf("origin_date","start_date","end_date",
        "segment_start_minute","segment_end_minute","is_cross_day","duration_minutes")
    private val digest=Regex("[0-9a-f]{64}")
    private fun columns(c:Cursor,expected:Array<String>) {
        require(c.columnNames.toSet()==expected.toSet() && c.columnCount==expected.size){"API Cursor 字段不匹配"}
    }
    private fun text(c:Cursor,key:String,nullable:Boolean=false):String? {
        val i=c.getColumnIndexOrThrow(key)
        if(c.isNull(i)){require(nullable){"API 字段 $key 为空"};return null}
        require(c.getType(i)==Cursor.FIELD_TYPE_STRING){"API 字段 $key 类型错误"}
        return c.getString(i)
    }
    private fun number(c:Cursor,key:String):Long {
        val i=c.getColumnIndexOrThrow(key)
        require(!c.isNull(i)&&c.getType(i)==Cursor.FIELD_TYPE_INTEGER){"API 字段 $key 类型错误"}
        return c.getLong(i)
    }
    @Suppress("DEPRECATION")
    private fun extras(c:Cursor,date:LocalDate?,apiVersion:Int):Bundle {
        require(apiVersion in 1..2){"不支持的 API 版本"}
        val b=Bundle(c.extras)
        val keys=setOf("status","complete","api_version","identity_version","source_id","date","time_zone","snapshot_token","row_count")
        require(keys.all{b.containsKey(it)}){"API extras 不完整"}
        require(b.get("status")=="ok" && b.get("complete")==true && b.get("api_version")==apiVersion && b.get("identity_version")==1){"API 版本或完整性错误"}
        require(b.get("source_id")==TimeBricksIdentity.SOURCE && b.get("date")==date?.toString()){"API 来源或日期错误"}
        require(b.get("time_zone") is String && b.get("snapshot_token") is String){"API 元数据类型错误"}
        ZoneId.of(b.getString("time_zone"))
        require(digest.matches(b.getString("snapshot_token")!!)){"API 快照摘要无效"}
        require(b.get("row_count") is Int && b.getInt("row_count")>=0 && b.getInt("row_count")==c.count){"API 行数不完整"}
        return b
    }
    fun meta(c:Cursor,expectedPermission:String=TimeBricksIdentity.PERMISSION,apiVersion:Int=1) {
        columns(c,metaColumns); val b=extras(c,null,apiVersion)
        require(c.count==1 && c.moveToNext()){"API meta 必须为一行"}
        require(number(c,"api_version")==apiVersion.toLong() && number(c,"identity_version")==1L && number(c,"read_only")==1L)
        // Storage JSON is descriptive metadata. API/identity versions govern this reader;
        // only the ZIP decoder depends on the storage schema and must keep strict bounds.
        require(number(c,"data_json_version") in 1L..Int.MAX_VALUE.toLong()){"无效时间积木 JSON 版本"}
        require(text(c,"source_id")==TimeBricksIdentity.SOURCE && text(c,"read_permission")==expectedPermission)
        require(text(c,"access_mode")=="signature_or_user_uri_grant" && text(c,"status")=="ok")
        require(text(c,"time_zone")==b.getString("time_zone") && text(c,"snapshot_token")==b.getString("snapshot_token"))
        require(!c.moveToNext()){"API meta 包含额外行"}
        val after=extras(c,null,apiVersion)
        require(after.getString("snapshot_token")==b.getString("snapshot_token") && after.getString("time_zone")==b.getString("time_zone"))
    }
    fun events(c:Cursor,date:LocalDate,apiVersion:Int=1):List<ReviewEvent> {
        columns(c,if(apiVersion==1)eventColumns else eventColumnsV2);val b=extras(c,date,apiVersion); val zone=ZoneId.of(b.getString("time_zone"))
        val result=mutableListOf<ReviewEvent>();val natives=mutableSetOf<String>()
        var previous:Pair<Long,String>?=null
        while(c.moveToNext()) {
            require(number(c,"_id")==result.size.toLong()){"API 行序号不完整"} // Validation only; never the domain ID.
            require(text(c,"source_id")==TimeBricksIdentity.SOURCE && text(c,"date")==date.toString())
            require(text(c,"time_zone")==zone.id)
            val source=text(c,"source_event_id")!!; val native=text(c,"native_event_id")!!
            require(native.isNotBlank() && natives.add(native))
            val rule=text(c,"repeat_rule_id",true);val kind=text(c,"source_kind")!!
            val override=number(c,"is_override");require(override in 0L..1L)
            fun calendar(key:String):LocalDate {
                val value=text(c,key)!!
                return LocalDate.parse(value).also { require(it.toString()==value){"API 日期格式错误"} }
            }
            val origin=if(apiVersion==1)date else calendar("origin_date")
            when(kind) {
                "repeat" -> require(!rule.isNullOrBlank() && source=="rule:$rule" && native==TimeBricksIdentity.nativeRepeat(rule,origin.toEpochDay()))
                "template" -> require(rule==null && Regex("template-[0-9a-f]{64}").matches(source) && override==0L)
                "dated" -> require(rule==null && source=="event:$native" && override==0L)
                else -> error("API 事件来源类型无效")
            }
            val instance=text(c,"event_instance_id")!!
            require(instance==TimeBricksIdentity.instance(origin,source)){"API 实例身份不匹配"}
            val start=number(c,"start_minute");val end=number(c,"end_minute")
            val startDate=if(apiVersion==1)date else calendar("start_date")
            val endDate=if(apiVersion==1)date else calendar("end_date")
            require(start in 0L..1439L && end in (if(apiVersion==1)1L..1440L else 0L..1439L))
            val relativeStart=(startDate.toEpochDay()-date.toEpochDay())*1440+start
            val relativeEnd=(endDate.toEpochDay()-date.toEpochDay())*1440+end
            require(relativeEnd>relativeStart){"API 完整区间无效"}
            val startMs=number(c,"start_time_ms");val endMs=number(c,"end_time_ms")
            require(startMs==TimeBricksIdentity.timestamp(startDate,start.toInt(),zone) &&
                endMs==TimeBricksIdentity.timestamp(endDate,end.toInt(),zone) && endMs>startMs){"API 时间戳不一致"}
            val segmentStart=if(apiVersion==1)start else number(c,"segment_start_minute")
            val segmentEnd=if(apiVersion==1)end else number(c,"segment_end_minute")
            require(segmentStart in 0L..1439L && segmentEnd in 1L..1440L && segmentEnd>segmentStart)
            require(segmentStart==maxOf(0L,relativeStart) && segmentEnd==minOf(1440L,relativeEnd)){"API 当日片段不一致"}
            if(apiVersion==2) {
                val cross=number(c,"is_cross_day")
                require(cross in 0L..1L && (cross==1L)==(Math.floorDiv(relativeStart,1440L)!=Math.floorDiv(relativeEnd-1,1440L)))
                require(number(c,"duration_minutes")==relativeEnd-relativeStart){"API 完整时长不一致"}
            }
            val cat=text(c,"category_id")!!;val name=text(c,"category_name")!!
            val child=text(c,"subcategory_id",true);val childName=text(c,"subcategory_name",true)
            require(cat.isNotBlank() && name.isNotBlank() && (child==null)==(childName==null))
            require(child==null || child.isNotBlank() && !childName.isNullOrBlank())
            require(number(c,"color_argb") in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
            require(text(c,"notes",true)==null){"API 不支持备注"}
            var event=TimeBricksIdentity.event(origin,source,native,segmentStart.toInt(),segmentEnd.toInt(),cat,name,child,childName)
            // Preserve ordinary v1 keys, including 24:00. Cross-day/moved events also
            // fingerprint their complete wall-clock interval so a tail edit invalidates
            // decisions on unchanged middle slices, without changing the stable ID.
            if(apiVersion==2 && (origin!=date || relativeStart<0 || relativeEnd>1440)) {
                event=event.copy(contentIdentity=TimeBricksIdentity.hash("full-interval-v2",cat,child.orEmpty(),
                    startDate.toString(),start.toString(),endDate.toString(),end.toString()))
            }
            require(text(c,"title")==event.title){"API 标题与分类不一致"}
            previous?.let{require(it.first<relativeStart || it.first==relativeStart && it.second<=native){"API 排序不完整"}}
            previous=relativeStart to native;result+=event
        }
        require(result.size==b.getInt("row_count") && result.map{it.id}.distinct().size==result.size){"API 读取不完整或身份冲突"}
        val after=extras(c,date,apiVersion)
        require(after.getString("snapshot_token")==b.getString("snapshot_token") && after.getString("time_zone")==zone.id && after.getInt("row_count")==result.size)
        return result
    }
}

internal class ApiFirstReviewDataSource(private val api:ReviewDataSource,private val backup:ReviewDataSource?):ReviewDataSource {
    override val track=ReviewTrack.PLAN
    override fun readDay(date:LocalDate):ReviewSourceDay {
        try {return api.readDay(date)} catch(e:Exception) {
            if(e is java.util.concurrent.CancellationException || e is android.os.OperationCanceledException)throw e
            if(backup==null)throw e
            try {return backup.readDay(date).let{it.copy(sourceLabel="${it.sourceLabel}（API 失败，备份回退：${e.message}）",fallback=true)}}
            catch(f:Exception) {f.addSuppressed(e);throw IllegalStateException("API：${e.message}；备份：${f.message}",f)}
        }
    }
}
