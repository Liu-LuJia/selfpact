package com.vera.selfpact

import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal object TimeBricksBackupCodec {
    const val MAX_BYTES=34*1024*1024
    private const val MAX_JSON=32*1024*1024
    private fun json(bytes:ByteArray):JSONObject {
        require(bytes.isNotEmpty()&&bytes.size<=MAX_JSON){"备份为空或过大"}
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        return StrictBackupJson(text).read()
    }
    fun read(bytes:ByteArray,date:LocalDate,zone:ZoneId):ReviewSourceDay {
        require(date.year in 1..9998)
        require(bytes.size<=MAX_BYTES){"备份过大"}
        var zipTime=0L
        val payload=if(bytes.size>=4 && bytes[0]==80.toByte() && bytes[1]==75.toByte()) {
            val files=mutableMapOf<String,ByteArray>()
            ZipInputStream(bytes.inputStream()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry?:break
                    require(!entry.isDirectory && entry.name in setOf("manifest.json","backup.json") && entry.name !in files){"ZIP 文件名无效或重复"}
                    files[entry.name]=zip.readReviewBytes(if(entry.name=="manifest.json")16*1024 else MAX_JSON)
                    zip.closeEntry()
                }
            }
            val header=json(requireNotNull(files["manifest.json"]){"ZIP 缺少 manifest"})
            val data=requireNotNull(files["backup.json"]){"ZIP 缺少 backup.json"}
            require(header.keys().asSequence().toSet()==setOf("format","version","createdAt","payload","sha256"))
            require(header.get("format")=="com.vera.timebricks.autobackup" && header.get("version")==1L && header.get("payload")=="backup.json")
            val sha=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(java.util.Locale.ROOT,it.toInt() and 255)}
            require(header.get("sha256")==sha){"ZIP 数据 SHA-256 校验失败"}
            require(header.get("createdAt") is String);zipTime=Instant.parse(header.getString("createdAt")).toEpochMilli()
            data
        } else bytes
        val root=json(payload)
        var generated=zipTime
        val d=if(root.has("format")) {
            require(root.keys().asSequence().toSet()==setOf("format","backupVersion","generatedAt","generator","data"))
            require(root.get("format")=="com.vera.timebricks.backup" && root.get("backupVersion")==1L)
            require(root.get("generator") is String && root.get("generatedAt") is String)
            generated=Instant.parse(root.getString("generatedAt")).toEpochMilli()
            root.getJSONObject("data")
        } else root
        validateBackupShape(d)
        require(d.getInt("version") in 3..6){"JSON v1/v2 的示例日程无法可靠迁移，请使用 API 或新版备份；原快照已保留"}
        validate(d)
        val day=date.toEpochDay();val history=d.getJSONArray("defaultHistory").objects()
        val own=d.getJSONArray("days").objects().singleOrNull{it.getLong("day")==day}
        val default=history.lastOrNull{it.getLong("fromDay")<=day}
        data class Row(val event:JSONObject,val native:String,val source:String)
        val rows=mutableListOf<Row>()
        if(own!=null) own.getJSONArray("events").objects().forEach { e ->
            val native=e.getString("id")
            val known=if(native.startsWith("inherited-")) history.flatMap { h -> h.getJSONArray("events").objects().map { item ->
                TimeBricksIdentity.nativeTemplate(day,h.opt("templateId"),h.getInt("revision"),item.getString("id")) to
                    TimeBricksIdentity.template(h.getString("templateId"),item.getString("id"))
            }}.toMap()[native] else null
            rows+=Row(e,native,if(e.has("scheduleIdentity"))e.getString("scheduleIdentity") else known?:"event:$native")
        } else if(default!=null) default.getJSONArray("events").objects().forEach { e ->
            rows+=Row(e,TimeBricksIdentity.nativeTemplate(day,default.opt("templateId"),default.getInt("revision"),e.getString("id")),
                TimeBricksIdentity.template(default.getString("templateId"),e.getString("id")))
        }
        d.optJSONArray("repeatRules").objects().forEach { r ->
            val v=r.getJSONArray("versions").objects().lastOrNull{it.getLong("fromDay")<=day}?:return@forEach
            if(v.getString("status")!="active")return@forEach
            val ex=d.getJSONArray("repeatExceptions").objects().singleOrNull{it.getString("ruleId")==r.getString("id") && it.getLong("day")==day}
            val weekdays=v.getJSONArray("weekdays")
            val match=day>=v.getLong("startDay") && (v.isNull("endDay")||day<=v.getLong("endDay")) &&
                (0 until weekdays.length()).any{weekdays.getInt(it)==date.dayOfWeek.value}
            val event=if(ex!=null)ex.optJSONArray("replacement").objects().singleOrNull() else if(match)v.getJSONArray("events").objects().singleOrNull() else null
            if(event!=null) rows+=Row(event,TimeBricksIdentity.nativeRepeat(r.getString("id"),day),"rule:${r.getString("id")}")
        }
        require(rows.map{it.native}.distinct().size==rows.size){"日程原始 ID 冲突"}
        val cats=d.getJSONArray("categories").objects().associateBy{it.getString("id")}
        val events=rows.filter { row -> d.optJSONArray("categoryPauses").objects().none { p ->
            p.getString("parentId")==row.event.getString("categoryId") &&
                (p.isNull("childId")||p.getString("childId")==row.event.getString("childId")) &&
                day>=p.getLong("fromDay") && (p.isNull("untilDay")||day<p.getLong("untilDay"))
        }}.sortedWith(compareBy<Row>{it.event.getInt("start")}.thenBy{it.native}).map { row ->
            val e=row.event; val c=cats.getValue(e.getString("categoryId"))
            val child=c.getJSONArray("children").objects().singleOrNull{it.getString("id")==e.getString("childId")}
            val start=e.getInt("start");val end=e.getInt("end")
            require(TimeBricksIdentity.timestamp(date,end,zone)>TimeBricksIdentity.timestamp(date,start,zone)){"TB_TIME_ZONE_CONFLICT"}
            TimeBricksIdentity.event(date,row.source,row.native,start,end,c.getString("id"),c.getString("name"),child?.getString("id"),child?.getString("name"))
        }
        require(events.map{it.id}.distinct().size==events.size){"日程实例 ID 冲突"}
        return ReviewSourceDay(date,events,"时间积木 ZIP/JSON",generatedAt=generated)
    }

    /** Validate references and all stored sections before expanding even an empty requested day. */
    private fun validate(d:JSONObject) {
        fun unique(values:List<String>){require(values.all{it.isNotBlank()}&&values.distinct().size==values.size){"备份 ID 为空或重复"}}
        fun validDay(day:Long){LocalDate.ofEpochDay(day)}
        val cats=d.getJSONArray("categories").objects()
        unique(cats.flatMap{c->listOf(c.getString("id"))+c.getJSONArray("children").objects().map{it.getString("id")}})
        cats.forEach{c->require(c.getString("name").isNotBlank());c.getJSONArray("children").objects().forEach{require(it.getString("name").isNotBlank())}}
        fun eventList(a:JSONArray,base:Boolean=true):List<JSONObject> {
            val events=a.objects();unique(events.map{it.getString("id")})
            events.forEach { e ->
                require(!base || !e.getString("id").startsWith("repeat-"))
                require(e.getInt("start") in 0..1439 && e.getInt("end") in 1..1440 && e.getInt("end")>e.getInt("start"))
                val c=cats.singleOrNull{it.getString("id")==e.getString("categoryId")};requireNotNull(c){"分类引用不存在"}
                require(e.getString("childId").isEmpty()||c.getJSONArray("children").objects().any{it.getString("id")==e.getString("childId")})
                require(!e.has("scheduleIdentity")||Regex("template-[0-9a-f]{64}").matches(e.getString("scheduleIdentity")))
            }
            return events
        }
        val days=d.getJSONArray("days").objects();require(days.map{it.getLong("day")}.distinct().size==days.size)
        days.forEach {validDay(it.getLong("day"));val events=eventList(it.getJSONArray("events"));unique(events.map{e->e.optString("scheduleIdentity","event:${e.getString("id")}")})}
        val templates=d.getJSONArray("templates").objects();unique(templates.map{it.getString("id")})
        templates.forEach{require(it.getInt("revision")>0 && it.getString("name").isNotBlank());eventList(it.getJSONArray("events"))}
        val history=d.getJSONArray("defaultHistory").objects()
        require(history.zipWithNext().all{(a,b)->a.getLong("fromDay")<b.getLong("fromDay")})
        history.forEach { h ->
            validDay(h.getLong("fromDay"));eventList(h.getJSONArray("events"))
            require(if(h.isNull("templateId"))h.getJSONArray("events").length()==0 && h.getInt("revision")==0
                else h.getString("templateId").isNotBlank()&&h.getInt("revision")>0&&h.getString("name").isNotBlank())
        }
        history.lastOrNull()?.takeUnless{it.isNull("templateId")}?.let { h ->
            require(templates.any{it.getString("id")==h.getString("templateId") && !it.optBoolean("archived") && it.getInt("revision")==h.getInt("revision") &&
                it.getJSONArray("events").toString()==h.getJSONArray("events").toString()}){"当前模板引用不完整"}
        }
        val rules=d.optJSONArray("repeatRules").objects();unique(rules.map{it.getString("id")})
        rules.forEach { r ->
            val versions=r.getJSONArray("versions").objects();require(versions.isNotEmpty())
            require(versions.zipWithNext().all{(a,b)->a.getLong("fromDay")<b.getLong("fromDay") && a.getInt("revision")<b.getInt("revision")})
            require(versions.dropLast(1).none{it.getString("status")=="deleted"})
            versions.forEach { v ->
                validDay(v.getLong("fromDay"));validDay(v.getLong("startDay"))
                if(!v.isNull("endDay")){validDay(v.getLong("endDay"));require(v.getLong("endDay")>=v.getLong("startDay"))}
                require(v.getInt("revision")>0 && v.getString("name").isNotBlank() && v.getString("status") in listOf("active","paused","archived","deleted"))
                val w=v.getJSONArray("weekdays");val values=List(w.length()){w.getInt(it)}
                require(values.isNotEmpty()&&values.distinct().size==values.size&&values.all{it in 1..7})
                val events=eventList(v.getJSONArray("events"),false)
                require(if(v.optBoolean("removed"))events.isEmpty() else events.size==1)
            }
        }
        val exceptions=d.optJSONArray("repeatExceptions").objects()
        require(exceptions.map{it.getString("ruleId") to it.getLong("day")}.distinct().size==exceptions.size)
        exceptions.forEach { ex ->
            val day=ex.getLong("day");validDay(day)
            require(rules.any{it.getString("id")==ex.getString("ruleId") && it.getJSONArray("versions").getJSONObject(0).getLong("fromDay")<=day})
            if(!ex.isNull("replacement")) {
                val e=eventList(ex.getJSONArray("replacement"),false).single()
                require(e.getString("id")==TimeBricksIdentity.nativeRepeat(ex.getString("ruleId"),day))
            }
        }
        val pauses=d.optJSONArray("categoryPauses").objects()
        pauses.forEach { p ->
            val from=p.getLong("fromDay");validDay(from)
            if(!p.isNull("untilDay")){validDay(p.getLong("untilDay"));require(p.getLong("untilDay")>from)}
            val c=cats.single{it.getString("id")==p.getString("parentId")}
            val child=if(p.isNull("childId"))null else c.getJSONArray("children").objects().single{it.getString("id")==p.getString("childId")}
            require(!p.isNull("untilDay")||(child?:c).getBoolean("archived"))
        }
        pauses.groupBy{it.getString("parentId") to it.opt("childId")}.values.forEach { spans ->
            require(spans.zipWithNext().all{(a,b)->!a.isNull("untilDay")&&a.getLong("untilDay")<=b.getLong("fromDay")})
        }
    }
}

internal fun java.io.InputStream.readReviewBytes(limit:Int=TimeBricksBackupCodec.MAX_BYTES):ByteArray {
    val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(true){val n=read(buffer);if(n<0)break;require(out.size().toLong()+n<=limit){"备份过大"};out.write(buffer,0,n)}
    return out.toByteArray()
}
