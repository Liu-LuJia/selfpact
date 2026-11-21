package com.vera.selfpact
import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate

internal fun JSONArray?.objects(): List<JSONObject> = if(this==null) emptyList() else List(length()){getJSONObject(it)}
internal fun ReviewEvent.json()=JSONObject().put("id",id).put("start",start).put("end",end).put("title",title).put("note",note)
    .put("sourceId",sourceId).put("nativeId",nativeId).put("categoryId",categoryId).put("subcategoryId",subcategoryId)
    .put("contentIdentity",contentIdentity).put("legacyTitle",legacyTitle)
internal fun reviewEvents(a:JSONArray?)=a.objects().map{ReviewEvent(it.getString("id"),it.getInt("start"),it.getInt("end"),it.getString("title"),it.optString("note"),
    it.optString("sourceId"),it.optString("nativeId"),it.optString("categoryId"),it.optString("subcategoryId"),it.optString("contentIdentity"),it.optString("legacyTitle"))}

internal object ReviewDataLock { val lock=Any() }

/** Only local snapshots and review decisions. Never parses another app's backup format. */
internal class ReviewStore(val context:Context, private val preferencesName:String = "daily_review",
    private val settled:(LocalDate)->Boolean = {PactRepository.shared(context).reviewSettled(it.toString())}) {
    private val prefs=context.getSharedPreferences(preferencesName,Context.MODE_PRIVATE)
    fun save(key:String,value:String){check(prefs.edit().putString(key,value).commit()){ "保存失败" }}
    fun read(key:String)=prefs.getString(key,"") ?: ""
    /** -1 = once daily, 0 = on entry/manual only, >0 = foreground polling. */
    fun refreshMinutes()=read("refresh_minutes").toIntOrNull()?.takeIf{it in listOf(-1,0,5,15,30,60)} ?: 15
    fun setRefreshMinutes(minutes:Int){require(minutes in listOf(-1,0,5,15,30,60));save("refresh_minutes",minutes.toString())}
    fun dailyMinute()=read("daily_minute").toIntOrNull()?.coerceIn(0,1439) ?: 8*60
    fun setDailyMinute(minute:Int){require(minute in 0..1439);save("daily_minute",minute.toString())}
    fun sourceStatus(track:ReviewTrack,date:LocalDate):String = read("${track.storageKey}_source_$date")
    fun sourceReadTime(track:ReviewTrack,date:LocalDate):Long = read("${track.storageKey}_read_$date").toLongOrNull() ?: 0L
    fun cached(track:ReviewTrack,date:LocalDate):List<ReviewEvent> = reviewEvents(JSONArray(read("${track.storageKey}_$date")))
    fun decisions(date:LocalDate):Map<String,Int> {
        val j=runCatching{JSONObject(read("marks_$date"))}.getOrDefault(JSONObject())
        return j.keys().asSequence().associateWith{j.optInt(it)}
    }
    fun planSourceMode()=ReviewSourceMode.fromStored(read("plan_transport"))
    fun setPlanSourceMode(mode:ReviewSourceMode)=save("plan_transport",mode.value)
    fun planApiEnabled()=planSourceMode()==ReviewSourceMode.API
    fun lastAttempt(track:ReviewTrack)=read("${track.storageKey}_last_attempt_result")
    fun lastAttemptTime(track:ReviewTrack)=read("${track.storageKey}_last_attempt_time").toLongOrNull()?:0L
    private fun recordAttempt(track:ReviewTrack,date:LocalDate,result:String) {
        check(prefs.edit().putString("${track.storageKey}_last_attempt_result","$date · $result")
            .putString("${track.storageKey}_last_attempt_time",System.currentTimeMillis().toString()).commit()) {"保存读取状态失败"}
    }
    fun configured(track:ReviewTrack)=track==ReviewTrack.PLAN && planApiEnabled() || read(track.storageKey).isNotEmpty()
    fun sourceFailure(track:ReviewTrack,date:LocalDate)=read("${track.storageKey}_error_$date")
    fun saveDecisions(date:LocalDate,marks:Map<String,Int>)=synchronized(ReviewDataLock.lock) {
        check(!settled(date)){"已结算日期不能修改履约记录"}
        backupBeforeMigration()
        save("marks_$date",JSONObject(decisions(date)+marks).toString())
    }
    private fun backupBeforeMigration() {
        val target=java.io.File(context.noBackupFilesDir,"$preferencesName-before-timebricks-api-v1.json")
        if(target.exists())return
        val file=android.util.AtomicFile(target)
        val output=file.startWrite()
        try {output.write(JSONObject(prefs.all).toString().toByteArray(Charsets.UTF_8));file.finishWrite(output)}
        catch(e:Exception){file.failWrite(output);throw e}
    }
    // Serialize competing foreground/daily reads without blocking the UI during provider IO.
    // Settlement and decision changes share the short commit lock below.
    fun importDay(source:ReviewDataSource,date:LocalDate):List<ReviewEvent> = synchronized(importLock) import@{
        if(synchronized(ReviewDataLock.lock){settled(date)}) {
            recordAttempt(source.track,date,"已结算，保留原快照；未查询来源")
            return@import cached(source.track,date)
        }
        try {
        val result=source.readDay(date)
        require(result.date==date) { "数据来源返回了错误日期" }
        require(result.events.map{it.id}.distinct().size==result.events.size) { "数据来源包含重复事件编号" }
        require(result.events.all{it.start in 0..1439 && it.end in 1..1440 && it.end>it.start}) { "日程时间无效" }
        synchronized(ReviewDataLock.lock) commit@{
        if(settled(date)) {
            recordAttempt(source.track,date,"读取期间已结算，保留原快照")
            return@commit cached(source.track,date)
        }
        val previous=if(read("${source.track.storageKey}_$date").isNotEmpty())cached(source.track,date) else emptyList()
        // An older fallback must never roll a known snapshot back to stale or empty data.
        if(result.fallback && read("${source.track.storageKey}_$date").isNotEmpty() &&
            result.generatedAt<sourceReadTime(source.track,date) && previous.map{it.key}.toSet()!=result.events.map{it.key}.toSet())
            error("API 读取失败且备份早于已有快照，已保留原数据")
        backupBeforeMigration()
        val marks=if(source.track==ReviewTrack.PLAN)migrateReviewMarks(previous,result.events,decisions(date)) else decisions(date)
        check(prefs.edit().putString("${source.track.storageKey}_$date",JSONArray(result.events.map{it.json()}).toString())
            .putString("marks_$date",JSONObject(marks).toString())
            .putString("${source.track.storageKey}_source",result.sourceLabel)
            .putString("${source.track.storageKey}_source_$date",result.sourceLabel)
            .putString("${source.track.storageKey}_read_$date",System.currentTimeMillis().toString())
            .putString("${source.track.storageKey}_error_$date",if(result.fallback)result.sourceLabel else "")
            .putString("${source.track.storageKey}_last_attempt_result","$date · ${if(result.fallback)"回退成功" else "读取成功"} ${result.events.size} 项；实际来源：${result.sourceLabel}")
            .putString("${source.track.storageKey}_last_attempt_time",System.currentTimeMillis().toString())
            .commit()){ "保存快照失败" }
        result.events
        }
        } catch(e:Exception) {
            save("${source.track.storageKey}_error_$date",e.message?:"读取失败，保留快照")
            recordAttempt(source.track,date,"读取失败，保留原快照：${e.message?:"未知错误"}")
            throw e
        }
    }
    companion object {private val importLock=Any()}
}
/** Single composition point for data sources. Swap either factory for a future local API adapter. */
internal class ReviewSources(private val context:Context,private val store:ReviewStore) {
    fun forTrack(track:ReviewTrack):ReviewDataSource {
        val folder=store.read(track.storageKey)
        val backup=folder.takeIf{it.isNotEmpty()}?.let{BackupReviewDataSource(context,track,it)}
        return if(track==ReviewTrack.PLAN && store.planApiEnabled())ApiFirstReviewDataSource(TimeBricksApiDataSource(context),backup)
            else backup?:error("请先选择${if(track==ReviewTrack.PLAN)"时间积木" else "爱时间"}备份文件夹")
    }
}
