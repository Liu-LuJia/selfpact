package com.vera.selfpact

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal const val DEFAULT_SETTLEMENT_START = 22 * 60 + 30
internal const val DEFAULT_SETTLEMENT_END = 23 * 60

internal fun clockLabel(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

/** A window crossing midnight belongs to the date on which that window began. */
internal fun settlementDay(now: Long, start: Int = DEFAULT_SETTLEMENT_START, end: Int = DEFAULT_SETTLEMENT_END): String {
    val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val minute = local.hour * 60 + local.minute
    val date = if (start > end && minute < end) local.toLocalDate().minusDays(1) else local.toLocalDate()
    return date.toString()
}

internal fun shouldShowSettlement(
    now: Long, lastDay: String, start: Int = DEFAULT_SETTLEMENT_START, end: Int = DEFAULT_SETTLEMENT_END
): Boolean {
    if (start !in 0..1439 || end !in 0..1439 || start == end) return false
    val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val minute = local.hour * 60 + local.minute
    val inWindow = if (start < end) minute >= start && minute < end else minute >= start || minute < end
    return inWindow && settlementDay(now, start, end) != lastDay
}

internal class SettlementReminderStore(context: Context, preferencesName: String = "selfpact_reminder_v1") {
    private val notificationContext = context.applicationContext.takeIf { preferencesName == "selfpact_reminder_v1" }
    private fun refreshNotifications() { notificationContext?.let { PactNotifications.requestSync(it) } }
    private val prefs = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    init {
        if (preferencesName == "selfpact_reminder_v1" && prefs.getInt("completionSemanticsVersion", 0) < 3) {
            prefs.edit().remove("lastDay").remove("snoozeUntil")
                .putInt("completionSemanticsVersion", 3).commit()
        }
    }
    var enabled by mutableStateOf(prefs.getBoolean("enabled", true))
        private set
    var start by mutableStateOf(prefs.getInt("startMinute", DEFAULT_SETTLEMENT_START).coerceIn(0, 1439))
        private set
    var end by mutableStateOf(prefs.getInt("endMinute", DEFAULT_SETTLEMENT_END).coerceIn(0, 1439))
        private set

    fun updateEnabled(value: Boolean) { enabled = value; prefs.edit().putBoolean("enabled", value).apply(); refreshNotifications() }
    fun updateWindow(newStart: Int, newEnd: Int) {
        require(newStart in 0..1439 && newEnd in 0..1439 && newStart != newEnd) { "开始和结束时间不能相同。" }
        if (newStart == start && newEnd == end) return
        val now = System.currentTimeMillis()
        val affectedDays = setOf(settlementDay(now, start, end), settlementDay(now, newStart, newEnd))
        check(prefs.edit().putInt("startMinute", newStart).putInt("endMinute", newEnd)
            .remove("lastDay").remove("snoozeUntil").commit()) { "结算时间未保存，请重试。" }
        start = newStart; end = newEnd
        notificationContext?.let { PactNotifications.resetSettlementReceipts(it, affectedDays) }
        refreshNotifications()
    }
    fun isDue(now: Long): Boolean = enabled &&
        shouldShowSettlement(now, prefs.getString("lastDay", "").orEmpty(), start, end)
    fun complete(now: Long) {
        prefs.edit().putString("lastDay", settlementDay(now, start, end)).remove("snoozeUntil").apply()
        refreshNotifications()
    }
}

internal fun settlementPopupDue(foreground: Boolean, deferredThisSession: Boolean, scheduleDue: Boolean): Boolean =
    foreground && !deferredThisSession && scheduleDue
