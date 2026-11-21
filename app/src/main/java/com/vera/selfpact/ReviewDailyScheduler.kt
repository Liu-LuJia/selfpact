package com.vera.selfpact

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/** A single daily wake-up, separate from foreground polling and reminder alarms. */
internal object ReviewDailyScheduler {
    const val ACTION="com.vera.selfpact.DAILY_REVIEW_IMPORT"
    private val executor=Executors.newSingleThreadExecutor()

    private fun intent(context:Context)=PendingIntent.getBroadcast(
        context,4213,Intent(context,ReviewDailyReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(context:Context) {
        val app=context.applicationContext
        val store=ReviewStore(app)
        val alarms=app.getSystemService(AlarmManager::class.java)
        val pending=intent(app)
        if(store.refreshMinutes()!=-1||!store.configured(ReviewTrack.PLAN)&&!store.configured(ReviewTrack.ACTUAL)) {
            alarms.cancel(pending)
            return
        }
        val zone=ZoneId.systemDefault()
        val now=java.time.ZonedDateTime.now(zone)
        val instant=nextDailyReviewTime(now,store.dailyMinute()).toInstant().toEpochMilli()
        if(PactNotifications.exactAllowed(app)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,instant,pending)
                return
            }catch(_:SecurityException){/* Approximate delivery remains available. */}
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,instant,pending)
    }

    fun runAsync(context:Context,done:()->Unit) {
        val app=context.applicationContext
        executor.execute {
            try {
                val date=LocalDate.now()
                val store=ReviewStore(app)
                val sources=ReviewSources(app,store)
                val repo=PactRepository.shared(app)
                val results=mutableListOf<String>()
                if(repo.reviewSettled(date.toString()))results+="今日已结算，保留核对快照"
                else ReviewTrack.entries.filter{store.configured(it)}.forEach{track->
                    val name=if(track==ReviewTrack.PLAN)"时间积木" else "爱时间"
                    try {
                        val events=store.importDay(sources.forTrack(track),date)
                        results+="$name：已更新 ${events.size} 项"
                    } catch(e:Exception) {
                        Log.w("SelfPactDailyReview","Import failed: $name",e)
                        results+="$name：读取失败（${e.message ?: "未知错误"}）"
                    }
                }
                store.save("last_daily_run",date.toString())
                store.save("last_daily_result",results.joinToString("；"))
            }catch(e:Exception){Log.e("SelfPactDailyReview","Scheduled import failed",e)}
            finally{done()}
        }
    }
}

class ReviewDailyReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action!=ReviewDailyScheduler.ACTION)return
        val result=goAsync()
        // Schedule the next occurrence before IO, even if reading today's backup fails.
        try{ReviewDailyScheduler.schedule(context)}catch(e:Exception){
            Log.e("SelfPactDailyReview","Unable to schedule next import",e)
        }
        ReviewDailyScheduler.runAsync(context){result.finish()}
    }
}
