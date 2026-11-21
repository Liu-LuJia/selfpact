package com.vera.selfpact

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.json.JSONArray

/** API契约-v1: length-prefixed UTF-8, independent of transport and mutable content. */
internal object TimeBricksIdentity {
    const val SOURCE = "com.vera.timebricks"
    const val AUTHORITY = "$SOURCE.schedule"
    const val PERMISSION = "$SOURCE.permission.READ_SCHEDULE"
    fun hash(vararg parts:String):String {
        val digest=MessageDigest.getInstance("SHA-256")
        parts.forEach { val bytes=it.toByteArray(Charsets.UTF_8); digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes) }
        return digest.digest().joinToString(""){"%02x".format(java.util.Locale.ROOT,it.toInt() and 255)}
    }
    fun template(template:String,item:String)="template-"+hash(template,item)
    fun instance(date:LocalDate,sourceKey:String)="tb1-"+hash(date.toEpochDay().toString(),sourceKey)
    fun nativeTemplate(day:Long,template:Any?,revision:Int,item:String)="inherited-"+UUID.nameUUIDFromBytes(
        JSONArray().put(day).put(template).put(revision).put(item).toString().toByteArray(Charsets.UTF_8))
    fun nativeRepeat(rule:String,day:Long)="repeat-"+UUID.nameUUIDFromBytes(
        JSONArray().put(rule).put(day).toString().toByteArray(Charsets.UTF_8))
    fun timestamp(date:LocalDate,minute:Int,zone:ZoneId)=date.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
    fun event(date:LocalDate,sourceKey:String,nativeId:String,start:Int,end:Int,categoryId:String,
              categoryName:String,childId:String?,childName:String?):ReviewEvent {
        val title=categoryName+(childName?.let{"·$it"}?:"")
        return ReviewEvent("$SOURCE:${instance(date,sourceKey)}",start,end,title,sourceId=SOURCE,
            nativeId=nativeId,categoryId=categoryId,subcategoryId=childId.orEmpty(),
            contentIdentity=hash(categoryId,childId.orEmpty()),
            legacyTitle=categoryName+(childName?.let{" · $it"}?:""))
    }
}

/** Never infer identity from equal titles/times. Only an exact native ID and content can migrate. */
internal fun migrateReviewMarks(old:List<ReviewEvent>,fresh:List<ReviewEvent>,marks:Map<String,Int>):Map<String,Int> {
    val result=marks.toMutableMap()
    fresh.forEach { event ->
        if(event.sourceId!=TimeBricksIdentity.SOURCE || event.key in result)return@forEach
        // Legacy snapshots contain only a daily interval, so cannot prove that a
        // multi-day/moved event's complete interval is unchanged.
        if(event.contentIdentity!=TimeBricksIdentity.hash(event.categoryId,event.subcategoryId))return@forEach
        val matches=old.filter { previous ->
            previous.sourceId.isEmpty() && previous.id==event.nativeId &&
                previous.start==event.start && previous.end==event.end && previous.note==event.note &&
                previous.title==event.legacyTitle
        }
        if(matches.size==1 && fresh.count{it.nativeId==event.nativeId}==1)
            marks[matches.single().key]?.let{result[event.key]=it}
    }
    return result
}
