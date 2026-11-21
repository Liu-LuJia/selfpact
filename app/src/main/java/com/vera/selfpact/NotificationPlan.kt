package com.vera.selfpact

import java.time.Instant
import java.time.ZoneId

internal data class NotificationOptions(
    val enabled: Boolean = false,
    val tasks: Boolean = true, val penalties: Boolean = true, val settlement: Boolean = true,
    val taskSince: Long = Long.MAX_VALUE, val penaltySince: Long = Long.MAX_VALUE
)

internal data class ReminderItem(
    val key: String, val kind: String, val targetId: String, val due: Long,
    val title: String, val expires: Long = Long.MAX_VALUE
)

/** No side effects: reading a deadline never decides whether a promise was kept. */
internal fun notificationPlan(
    snapshot: PactSnapshot, options: NotificationOptions, now: Long,
    settlementEnabled: Boolean, start: Int, end: Int, popupDay: String,
    zone: ZoneId = ZoneId.systemDefault()
): List<ReminderItem> {
    if (!options.enabled) return emptyList()
    val result = mutableListOf<ReminderItem>()
    if (options.tasks) snapshot.pacts.filter {
        !it.recurring && it.status == "open" && (it.due >= options.taskSince || it.created >= options.taskSince)
    }.forEach { result += ReminderItem("task:${it.id}:${it.due}", "task", it.id, it.due, it.title) }
    if (options.penalties) snapshot.responsibilities.filter {
        it.status == "open" && (it.due >= options.penaltySince || it.occurred >= options.penaltySince)
    }.forEach { result += ReminderItem("penalty:${it.id}:${it.due}", "penalty", it.id, it.due, it.text) }
    if (options.settlement && settlementEnabled && start in 0..1439 && end in 0..1439 && start != end) {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // Yesterday covers an active cross-midnight window; future dates cover DST gaps.
        (-1L..2L).forEach { offset ->
            val date = today.plusDays(offset)
            val begin = date.atTime(start / 60, start % 60).atZone(zone).toInstant().toEpochMilli()
            val endDate = if (start > end) date.plusDays(1) else date
            val finish = endDate.atTime(end / 60, end % 60).atZone(zone).toInstant().toEpochMilli()
            val due = begin
            if (finish > now && finish > due && date.toString() != popupDay) {
                result += ReminderItem("settlement:$date", "settlement", date.toString(), due,
                    "检查一下承诺与责任吧。", finish)
            }
        }
    }
    return result.sortedBy { it.due }
}

internal fun remindersDue(plan: List<ReminderItem>, now: Long) = plan.filter { it.due <= now && now < it.expires }
internal fun nextReminderTime(plan: List<ReminderItem>, now: Long): Long? =
    plan.flatMap { listOf(it.due, it.expires) }.filter { it > now && it != Long.MAX_VALUE }.minOrNull()

internal fun reminderReceiptKeys(
    snapshot: PactSnapshot, plan: List<ReminderItem>, now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault()
): Set<String> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // Keep recent daily receipts even after a window expires or its start time changes.
    val settlementDays = (-2L..2L).map { "settlement:${today.plusDays(it)}" }
    return snapshot.pacts.map { "task:${it.id}:${it.due}" }.toSet() +
        snapshot.responsibilities.map { "penalty:${it.id}:${it.due}" } + settlementDays +
        plan.filter { it.kind == "settlement" }.map { it.key }
}

internal data class NotificationOpen(val kind: String, val id: String, val token: Long)
