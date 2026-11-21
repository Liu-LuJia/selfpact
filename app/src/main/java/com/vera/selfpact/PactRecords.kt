package com.vera.selfpact

internal fun pactCommitment(p: Pact): String {
    val title = p.title.trim()
    val standard = p.standard.trim()
    return when {
        standard.isEmpty() || title == standard -> title
        title.isEmpty() || standard.startsWith("$title\n") -> standard
        else -> "$title\n$standard"
    }
}

internal fun canEditNotes(p: Pact, now: Long): Boolean =
    p.status == "open" && (p.recurring || now < p.due)

internal fun breachReason(snapshot: PactSnapshot, penaltyId: String): String =
    eventReason(snapshot.events.lastOrNull { it.kind == "breach" && it.penaltyId == penaltyId })

internal fun eventReason(e: PactEvent?): String {
    if (e == null) return ""
    if (e.reason.isNotBlank()) return e.reason
    if (e.detail.startsWith("手动确认") || e.detail.startsWith("确认未按期") ||
        e.detail.startsWith("责任超过截止") || e.detail.startsWith("任务在截止")) return ""
    return e.detail.substringBefore("\n违约责任：").trim()
}

internal fun liveOutcomeEvents(events: List<PactEvent>): List<PactEvent> =
    events.filter { it.kind in listOf("fulfilled", "rule_fulfilled", "breach") }

/** Shared by the UI and the transactional write path, so loss protection cannot drift. */
internal class OutcomeIndex(snapshot: PactSnapshot) {
    val pactsById = snapshot.pacts.associateBy { it.id }
    val penaltiesById = snapshot.responsibilities.associateBy { it.id }
    val live = liveOutcomeEvents(snapshot.events)
    val outcomesById = live.associateBy { it.id }
    private val latestByPact = live.associateBy { it.pactId }
    private val lostPenaltyIds = snapshot.events.filter { it.kind == "lost" }.map { it.penaltyId }.toSet()

    fun canWithdraw(event: PactEvent): Boolean {
        if (outcomesById[event.id] != event) return false
        val p = pactsById[event.pactId] ?: return false
        if (p.recurring) {
            if (p.status != "open") return false
        } else {
            if (latestByPact[p.id]?.id != event.id) return false
            val expectedStatus = if (event.kind == "breach") "breached" else "fulfilled"
            if (p.status != expectedStatus) return false
        }
        if (event.penaltyId.isNotEmpty()) {
            val penalty = penaltiesById[event.penaltyId] ?: return false
            if (penalty.pactId != p.id || penalty.status !in listOf("open", "done") || penalty.id in lostPenaltyIds) return false
        }
        return true
    }
}

internal data class ContractEntry(val pact: Pact? = null, val penalty: Responsibility? = null) {
    val key: String get() = pact?.id ?: requireNotNull(penalty).id
    val due: Long get() = pact?.let { if (it.recurring) Long.MAX_VALUE else it.due } ?: requireNotNull(penalty).due
}

internal fun contractEntries(snapshot: PactSnapshot, tab: Int): List<ContractEntry> {
    val pactsById = snapshot.pacts.associateBy { it.id }
    val pacts = snapshot.pacts.filter {
        when (tab) { 0 -> !it.recurring && it.status == "open"; 1 -> it.recurring && it.status == "open"; else -> it.status != "open" }
    }.map { ContractEntry(pact = it) }
    val penalties = if (tab !in 0..1) emptyList() else snapshot.responsibilities.filter {
        it.status == "open" && pactsById[it.pactId]?.recurring == (tab == 1)
    }.map { ContractEntry(penalty = it) }
    return (pacts + penalties).sortedBy { it.due }
}

/** Presentation of current outcomes and separately preserved amendments. */
internal data class PactRecord(
    val key: String, val pactId: String, val title: String,
    val category: String, val time: Long, val reason: String = "",
    val objective: Boolean = false, val penaltyId: String = "",
    val penaltyText: String = "", val penaltyStatus: String = "",
    val lossReason: String = "", val corrected: Boolean = false,
    val outcomeId: String = "", val withdrawable: Boolean = false,
    val before: String = "", val after: String = "", val legacyDetail: String = "",
    val notes: String = "", val penaltyDue: Long? = null
)

internal fun projectRecords(snapshot: PactSnapshot): List<PactRecord> {
    val index = OutcomeIndex(snapshot)
    val liveByPact = index.live.groupBy { it.pactId }
    val eventsByPenalty = snapshot.events.filter { it.penaltyId.isNotEmpty() }.groupBy { it.penaltyId }
    val rows = mutableListOf<PactRecord>()
    fun row(event: PactEvent, key: String): PactRecord {
        if (event.kind == "fulfilled" || event.kind == "rule_fulfilled") {
            return PactRecord(key, event.pactId, event.title, "fulfilled", event.recorded,
                outcomeId = event.id, withdrawable = index.canWithdraw(event), notes = event.notes)
        }
        val penalty = index.penaltiesById[event.penaltyId]
        val related = eventsByPenalty[event.penaltyId].orEmpty()
        val loss = related.lastOrNull { it.kind == "lost" }
        val correction = related.lastOrNull { it.kind == "correction" }
        val isLost = penalty?.status == "lost" || penalty?.status == "late"
        return PactRecord(key, event.pactId, event.title, if (isLost) "lost" else "breach",
            related.lastOrNull()?.recorded ?: event.recorded, eventReason(event), event.objective,
            penalty?.id.orEmpty(), penalty?.text.orEmpty(), penalty?.status.orEmpty(), eventReason(loss),
            correction != null && !isLost, outcomeId = event.id, withdrawable = index.canWithdraw(event), notes = event.notes, penaltyDue = penalty?.due)
    }
    snapshot.pacts.forEach { p ->
        val outcomes = liveByPact[p.id].orEmpty()
        if (p.recurring) outcomes.forEach { rows.add(row(it, it.id)) }
        else outcomes.lastOrNull()?.let { rows.add(row(it, p.id)) }
    }
    snapshot.events.filter { it.kind == "amended" }.forEach { e ->
        // Older versions kept complete before/after text in one immutable detail field.
        val beforeMarker = "\n\n原约定：\n"
        val afterMarker = "\n\n新约定：\n"
        val canParseLegacy = e.detail.contains(beforeMarker) && e.detail.substringAfter(beforeMarker).contains(afterMarker)
        val before = e.before.ifBlank { if (canParseLegacy) e.detail.substringAfter(beforeMarker).substringBefore(afterMarker) else "" }
        val after = e.after.ifBlank { if (canParseLegacy) e.detail.substringAfter(afterMarker) else "" }
        val reason = e.reason.ifBlank { if (canParseLegacy) e.detail.substringBefore(beforeMarker).removePrefix("原因：").trim() else "" }
        rows.add(PactRecord(e.id, e.pactId, e.title, "amended", e.recorded, reason = reason,
            before = before, after = after, legacyDetail = if (before.isBlank() && after.isBlank()) e.detail else ""))
    }
    return rows.sortedByDescending { it.time }
}
