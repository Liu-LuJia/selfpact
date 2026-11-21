package com.vera.selfpact
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate
import java.util.UUID

/** External schemas are contained in these two adapters. */
internal fun parsePlans(root:JSONObject,date:LocalDate):List<ReviewEvent> =
    TimeBricksBackupCodec.read(root.toString().toByteArray(Charsets.UTF_8),date,java.time.ZoneId.systemDefault()).events

internal fun parseActual(root:JSONObject,date:LocalDate):List<ReviewEvent>{
    val d=root.getJSONObject("itime.db3");val cats=d.getJSONArray("record_type").objects().associate{it.getString("type_id") to it.getString("type_name")};val sub=d.optJSONArray("RECORD_SUB_TYPE").objects().associate{it.getString("_id") to it.getString("TITLE")}
    fun minute(s:String):Int {val a=s.split(':');return a[0].toInt()*60+a[1].toInt()}
    return d.getJSONArray("record").objects().filter{it.optString("OP_TYPE")!="-1"}.flatMap{r->
        val rd=LocalDate.of(r.getInt("year"),r.getInt("month"),r.getInt("day"));val delta=(rd.toEpochDay()-date.toEpochDay()).toInt()*1440
        val start=minute(r.getString("start_time"));val end=minute(r.getString("end_time"));val s=delta+start;val e=delta+end+if(end<start)1440 else 0
        if(e<=0||s>=1440||e<=s)emptyList() else listOf(ReviewEvent(r.getString("record_id"),s.coerceAtLeast(0),e.coerceAtMost(1440),listOfNotNull(cats[r.optString("type_id")],sub[r.optString("sub_type_id")]).joinToString(" · ").ifEmpty{"实际记录"},r.optString("comment")))
    }.sortedBy{it.start}
}
