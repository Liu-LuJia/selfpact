package com.vera.selfpact

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import java.util.concurrent.Executors

internal class NotificationSettingsStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("selfpact_notifications_v1", Context.MODE_PRIVATE)
    fun read() = NotificationOptions(
        prefs.getBoolean("enabled", false), prefs.getBoolean("task", true),
        prefs.getBoolean("penalty", true), prefs.getBoolean("settlement", true),
        prefs.getLong("taskSince", Long.MAX_VALUE), prefs.getLong("penaltySince", Long.MAX_VALUE)
    )
    fun setEnabled(enabled: Boolean) {
        val edit = prefs.edit().putBoolean("enabled", enabled)
        if (enabled && !read().enabled) {
            val now = System.currentTimeMillis()
            edit.putLong("taskSince", now).putLong("penaltySince", now)
        }
        check(edit.commit()) { "提醒设置未保存，请重试。" }
        PactNotifications.requestSync(app)
    }
    fun setKind(kind: String, enabled: Boolean) {
        require(kind in listOf("task", "penalty", "settlement"))
        val edit = prefs.edit().putBoolean(kind, enabled)
        if (enabled && !prefs.getBoolean(kind, true) && kind != "settlement") {
            edit.putLong("${kind}Since", System.currentTimeMillis())
        }
        check(edit.commit()) { "提醒设置未保存，请重试。" }
        PactNotifications.requestSync(app)
    }
}

internal object PactNotifications {
    const val EXTRA_KIND = "selfpact_notification_kind"
    const val EXTRA_ID = "selfpact_notification_id"
    const val ACTION_TICK = "com.vera.selfpact.NOTIFICATION_TICK"
    private const val TAG_PREFIX = "selfpact.reminder."
    private val executor = Executors.newSingleThreadExecutor()
    private val kinds = listOf("task", "penalty", "settlement")
    fun channel(kind: String) = "selfpact_${kind}_v1"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val labels = listOf("承诺到期", "处罚到期", "结算提醒")
        kinds.forEachIndexed { index, kind ->
            manager.createNotificationChannel(NotificationChannel(channel(kind), labels[index], NotificationManager.IMPORTANCE_HIGH).apply {
                description = "自约${labels[index]}通知"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
        }
    }
    fun allowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    fun exactAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun requestSync(context: Context, finished: (() -> Unit)? = null) {
        val app = context.applicationContext
        executor.execute {
            try { sync(app) } catch (e: Exception) {
                Log.e("SelfPactReminders", "Unable to refresh reminders", e)
            } finally { finished?.invoke() }
        }
    }
    fun resetSettlementReceipts(context: Context, days: Set<String>) {
        val receipts = context.getSharedPreferences("selfpact_notification_receipts_v1", Context.MODE_PRIVATE)
        val sent = receipts.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        days.forEach { sent.remove("settlement:$it") }
        check(receipts.edit().putStringSet("sent", sent).commit()) { "结算提醒状态未保存。" }
        context.getSystemService(NotificationManager::class.java).cancel(TAG_PREFIX + "settlement", 0)
    }
    fun dismissSettlementNotification(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(TAG_PREFIX + "settlement", 0)
    }
    private fun tickIntent(context: Context) = PendingIntent.getBroadcast(context, 4107,
        Intent(context, PactAlarmReceiver::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun schedule(context: Context, next: Long?) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val pending = tickIntent(context)
        if (next == null) { manager.cancel(pending); return }
        // Reusing the PendingIntent replaces the old deadline without accumulating alarms.
        if (exactAllowed(context)) {
            try { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending); return }
            catch (_: SecurityException) { /* Permission may have changed since the check. */ }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
    }
    private fun sync(context: Context) {
        createChannels(context)
        val options = NotificationSettingsStore(context).read()
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!options.enabled || !allowed(context)) {
            schedule(context, null)
            kinds.forEach { manager.cancel(TAG_PREFIX + it, 0) }
            return
        }
        val snapshot = PactRepository.shared(context).snapshot()
        val reminderPrefs = context.getSharedPreferences("selfpact_reminder_v1", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val plan = notificationPlan(snapshot, options, now,
            reminderPrefs.getBoolean("enabled", true),
            reminderPrefs.getInt("startMinute", DEFAULT_SETTLEMENT_START),
            reminderPrefs.getInt("endMinute", DEFAULT_SETTLEMENT_END),
            reminderPrefs.getString("lastDay", "").orEmpty())
        val enabledPlan = plan.filter { manager.getNotificationChannel(channel(it.kind))?.importance != NotificationManager.IMPORTANCE_NONE }
        // Set the next wake-up first, so a delivery failure does not lose tomorrow's schedule.
        schedule(context, nextReminderTime(enabledPlan, now))
        val receipts = context.getSharedPreferences("selfpact_notification_receipts_v1", Context.MODE_PRIVATE)
        val sent = receipts.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        sent.retainAll(reminderReceiptKeys(snapshot, plan, now))
        val due = remindersDue(enabledPlan, now)
        val active = manager.activeNotifications.associateBy { it.tag.orEmpty() }
        kinds.forEach { kind ->
            val items = due.filter { it.kind == kind }
            val tag = TAG_PREFIX + kind
            if (items.isEmpty()) manager.cancel(tag, 0)
            else {
                val fresh = items.any { it.key !in sent }
                val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(items.joinToString("\n") { "${it.key}:${it.title}" }.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                val current = active[tag]
                if (fresh || (current != null && current.notification.extras.getString("selfpact_content") != fingerprint)) {
                    try {
                        manager.notify(tag, 0, notification(context, kind, items, fingerprint, !fresh))
                        sent.addAll(items.map { it.key })
                    } catch (e: SecurityException) { Log.w("SelfPactReminders", "Notification permission changed", e) }
                }
            }
        }
        // A receipt prevents resume/reboot from producing the same banner again.
        check(receipts.edit().putStringSet("sent", sent).commit()) { "提醒状态未保存。" }
    }
    private fun notification(context: Context, kind: String, items: List<ReminderItem>, fingerprint: String, silent: Boolean): Notification {
        val id = if (items.size == 1) items.single().targetId else ""
        val intent = Intent(context, MainActivity::class.java)
            .setAction("com.vera.selfpact.OPEN_REMINDER")
            .setData(Uri.parse("selfpact://reminder/$kind"))
            .putExtra(EXTRA_KIND, kind).putExtra(EXTRA_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, 4108, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = when (kind) {
            "task" -> if (items.size == 1) "承诺到期" else "${items.size} 项承诺待确认"
            "penalty" -> if (items.size == 1) "处罚到期" else "${items.size} 项处罚待确认"
            else -> "结算提醒"
        }
        val content = items.take(5).joinToString("\n") { it.title.take(180) } + if (items.size > 5) "\n点击查看全部" else ""
        return Notification.Builder(context, channel(kind))
            .setSmallIcon(R.drawable.ic_selfpact_notification)
            .setContentTitle(title).setContentText(if (items.size == 1) items.single().title.take(180) else "点击查看待处理事项")
            .setStyle(Notification.BigTextStyle().bigText(content))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(silent)
            .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setColor(android.graphics.Color.rgb(82, 127, 147))
            .addExtras(android.os.Bundle().apply { putString("selfpact_content", fingerprint) })
            .build()
    }
}

class PactAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PactNotifications.ACTION_TICK) return
        val result = goAsync()
        PactNotifications.requestSync(context) { result.finish() }
    }
}

class PactRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val allowed = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED")
        if (intent.action !in allowed) return
        val result = goAsync()
        try { ReviewDailyScheduler.schedule(context) }
        catch (e: Exception) { Log.e("SelfPactDailyReview", "Unable to restore daily import", e) }
        PactNotifications.requestSync(context) { result.finish() }
    }
}
