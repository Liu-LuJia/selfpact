package com.vera.selfpact

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val MINUTE_MS = 60_000L
internal const val HOUR_MS = 3_600_000L
internal fun minuteNow(): Long = System.currentTimeMillis() / MINUTE_MS * MINUTE_MS
internal fun pactTime(value: Long): String = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

internal data class Pact(
    val id: String, val title: String, val standard: String,
    val due: Long, val responsibility: String, val penaltyDue: Long,
    val recurring: Boolean, val penaltyHours: Int,
    val created: Long, val status: String = "open", val notes: String = ""
)
internal data class Responsibility(
    val id: String, val pactId: String, val title: String, val text: String,
    val due: Long, val occurred: Long, val status: String = "open"
)
internal data class PactEvent(
    val id: String, val pactId: String, val penaltyId: String,
    val kind: String, val title: String, val detail: String,
    val actual: Long, val recorded: Long, val reason: String = "", val objective: Boolean = false,
    val before: String = "", val after: String = "", val notes: String = ""
)
internal data class PactSnapshot(
    val pacts: List<Pact> = emptyList(),
    val responsibilities: List<Responsibility> = emptyList(),
    val events: List<PactEvent> = emptyList()
)
internal data class BackupImportResult(val pacts: Int, val responsibilities: Int, val events: Int, val skippedExisting: Int)

/** One durable transaction for each decision and its related records. */
internal class PactRepository(
    context: Context,
    name: String = "selfpact_ledger_v1.db",
    private val clock: () -> Long = { System.currentTimeMillis() }
) : SQLiteOpenHelper(context.applicationContext, name, null, 1) {
    private val reviewPreferences = context.applicationContext.getSharedPreferences("daily_review", Context.MODE_PRIVATE)
    private val notificationContext = context.applicationContext.takeIf { name == "selfpact_ledger_v1.db" }
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    companion object {
        @Volatile private var sharedInstance: PactRepository? = null
        fun shared(context: Context): PactRepository = sharedInstance ?: synchronized(this) {
            sharedInstance ?: PactRepository(context).also { sharedInstance = it }
        }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pacts (id TEXT PRIMARY KEY NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE responsibilities (id TEXT PRIMARY KEY NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE history (id TEXT PRIMARY KEY NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TRIGGER history_no_delete BEFORE DELETE ON history BEGIN SELECT RAISE(ABORT, 'History is append-only'); END")
        db.execSQL("CREATE TRIGGER history_no_update BEFORE UPDATE ON history BEGIN SELECT RAISE(ABORT, 'History is append-only'); END")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("需要兼容的数据迁移；不会清空现有记录。")
    }

    private fun now() = clock() / MINUTE_MS * MINUTE_MS
    private fun id() = UUID.randomUUID().toString()
    private fun readRows(db: SQLiteDatabase, table: String): List<JSONObject> =
        db.rawQuery("SELECT body FROM $table ORDER BY rowid", null).use { c ->
            buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
        }
    private fun one(db: SQLiteDatabase, table: String, id: String): JSONObject =
        db.rawQuery("SELECT body FROM $table WHERE id = ?", arrayOf(id)).use { c ->
            check(c.moveToFirst()) { "记录不存在，请关闭后重新打开。" }
            JSONObject(c.getString(0))
        }
    private fun write(db: SQLiteDatabase, table: String, id: String, json: JSONObject, insert: Boolean = false) {
        val values = ContentValues().apply { put("id", id); put("body", json.toString()) }
        if (insert) db.insertOrThrow(table, null, values)
        else check(db.update(table, values, "id = ?", arrayOf(id)) == 1) { "记录保存失败。" }
    }
    private fun transaction(action: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try { action(db); db.setTransactionSuccessful() } finally { db.endTransaction() }
        revision.value += 1
        notificationContext?.let {
            PactNotifications.requestSync(it)
            SelfPactWidget.updateAll(it)
        }
    }
    private fun event(db: SQLiteDatabase, pact: Pact, kind: String, detail: String, actual: Long, penaltyId: String = "", reason: String = "", objective: Boolean = false, before: String = "", after: String = "") {
        val eventId = id()
        write(db, "history", eventId, JSONObject().apply {
            put("id", eventId); put("pactId", pact.id); put("penaltyId", penaltyId)
            put("kind", kind); put("title", pact.title); put("detail", detail)
            put("actual", actual); put("recorded", clock()); put("reason", reason); put("objective", objective)
            put("before", before); put("after", after); put("notes", pact.notes)
        }, true)
    }
    private fun pact(j: JSONObject) = Pact(
        j.getString("id"), j.getString("title"), j.getString("standard"), j.getLong("due"),
        j.getString("responsibility"), j.getLong("penaltyDue"), j.getBoolean("recurring"),
        j.getInt("penaltyHours"), j.getLong("created"), j.getString("status"), j.optString("notes", "")
    )
    private fun penalty(j: JSONObject) = Responsibility(
        j.getString("id"), j.getString("pactId"), j.getString("title"), j.getString("text"),
        j.getLong("due"), j.getLong("occurred"), j.getString("status")
    )
    private fun Pact.json() = JSONObject().apply {
        put("id", id); put("title", title); put("standard", standard); put("due", due)
        put("responsibility", responsibility); put("penaltyDue", penaltyDue)
        put("recurring", recurring); put("penaltyHours", penaltyHours)
        put("created", created); put("status", status); put("notes", notes)
    }
    private fun Responsibility.json() = JSONObject().apply {
        put("id", id); put("pactId", pactId); put("title", title); put("text", text)
        put("due", due); put("occurred", occurred); put("status", status)
    }
    private fun PactEvent.json() = JSONObject().apply {
        put("id", id); put("pactId", pactId); put("penaltyId", penaltyId)
        put("kind", kind); put("title", title); put("detail", detail)
        put("actual", actual); put("recorded", recorded); put("reason", reason); put("objective", objective)
        put("before", before); put("after", after); put("notes", notes)
    }
    private fun historyEvent(j: JSONObject) = PactEvent(
        j.getString("id"), j.getString("pactId"), j.optString("penaltyId", ""),
        j.getString("kind"), j.getString("title"), j.optString("detail", ""),
        j.getLong("actual"), j.getLong("recorded"), j.optString("reason", ""), j.optBoolean("objective", false),
        j.optString("before", ""), j.optString("after", ""), j.optString("notes", "")
    )
    private fun details(p: Pact): String = buildString {
        append("承诺：${pactCommitment(p)}\n处罚：${p.responsibility}\n")
        if (p.notes.isNotBlank()) append("备注：${p.notes}\n")
        if (p.recurring) append("每次登记违约后 ${p.penaltyHours} 小时内履行责任。")
        else append("任务截止：${pactTime(p.due)}\n责任截止：${pactTime(p.penaltyDue)}")
    }
    private fun history(db: SQLiteDatabase): List<PactEvent> = readRows(db, "history").map(::historyEvent)
    private fun readSnapshot(db: SQLiteDatabase) = PactSnapshot(
        readRows(db, "pacts").map(::pact), readRows(db, "responsibilities").map(::penalty), history(db)
    )
    fun snapshot(): PactSnapshot {
        val db = readableDatabase
        db.beginTransaction()
        try {
            val result = readSnapshot(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
    fun backupJson(): String {
        val data = snapshot()
        return JSONObject().apply {
            put("format", "selfpact-backup")
            put("version", 1)
            put("createdAt", clock())
            put("dailyReview", JSONObject(reviewPreferences.all.filterKeys { it != "plan" && it != "actual" }))
            put("pacts", JSONArray(data.pacts.map { it.json() }))
            put("responsibilities", JSONArray(data.responsibilities.map { it.json() }))
            put("events", JSONArray(data.events.map { it.json() }))
        }.toString(2)
    }

    fun importBackupJson(text: String): BackupImportResult {
        require(text.length <= 20_000_000) { "备份文件过大。" }
        val root = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("无法读取备份文件。") }
        require(root.optString("format") == "selfpact-backup" && root.optInt("version") == 1) { "这不是受支持的自约备份。" }
        fun objects(name: String): List<JSONObject> {
            val array = root.getJSONArray(name)
            return List(array.length()) { array.getJSONObject(it) }
        }
        val incomingPacts = objects("pacts").map(::pact)
        val incomingResponsibilities = objects("responsibilities").map(::penalty)
        val incomingEvents = objects("events").map(::historyEvent)
        require(incomingPacts.map { it.id }.distinct().size == incomingPacts.size &&
            incomingResponsibilities.map { it.id }.distinct().size == incomingResponsibilities.size &&
            incomingEvents.map { it.id }.distinct().size == incomingEvents.size) { "备份中存在重复编号。" }
        val pactIds = incomingPacts.map { it.id }.toSet()
        require(incomingResponsibilities.all { it.pactId in pactIds } && incomingEvents.all { it.pactId in pactIds || (it.kind == "review_settled" && it.id.startsWith("review:")) }) {
            "备份中的关联数据不完整。"
        }
        require(incomingPacts.all { it.id.isNotBlank() && it.title.length <= 120 && it.standard.length <= 4000 && it.responsibility.length <= 4000 && it.notes.length <= 4000 } &&
            incomingResponsibilities.all { it.id.isNotBlank() && it.text.length <= 4000 } &&
            incomingEvents.all { it.id.isNotBlank() && it.kind.isNotBlank() && it.reason.length <= 4000 && it.detail.length <= 20_000 && it.notes.length <= 4000 }) {
            "备份中存在无效或过长的内容。"
        }
        var result = BackupImportResult(0, 0, 0, 0)
        transaction { db ->
            val current = readSnapshot(db)
            val existingPacts = current.pacts.map { it.id }.toSet()
            val existingResponsibilities = current.responsibilities.map { it.id }.toSet()
            val existingEvents = current.events.map { it.id }.toSet()
            val importPacts = incomingPacts.filter { p ->
                p.id !in existingPacts &&
                    incomingResponsibilities.none { it.pactId == p.id && it.id in existingResponsibilities } &&
                    incomingEvents.none { it.pactId == p.id && it.id in existingEvents }
            }
            val importIds = importPacts.map { it.id }.toSet()
            val importResponsibilities = incomingResponsibilities.filter {
                it.pactId in importIds && it.id !in existingResponsibilities
            }
            val importEvents = incomingEvents.filter { (it.pactId in importIds || it.kind == "review_settled") && it.id !in existingEvents }
            importPacts.forEach { write(db, "pacts", it.id, it.json(), true) }
            importResponsibilities.forEach { write(db, "responsibilities", it.id, it.json(), true) }
            importEvents.forEach { write(db, "history", it.id, it.json(), true) }
            result = BackupImportResult(importPacts.size, importResponsibilities.size, importEvents.size,
                incomingPacts.size - importPacts.size)
        }
        root.optJSONObject("dailyReview")?.let { j ->
            val edit = reviewPreferences.edit()
            j.keys().forEach { k -> if (k != "plan" && k != "actual" && !reviewPreferences.contains(k)) edit.putString(k, j.getString(k)) }
            check(edit.commit()) { "核对草稿恢复失败，合约已恢复，请重试。" }
        }
        return result
    }
    fun create(title: String, standard: String, due: Long, responsibility: String,
               penaltyDue: Long, recurring: Boolean, penaltyHours: Int,
               requestKey: String = UUID.randomUUID().toString(), notes: String = "") = transaction { db ->
        val alreadySaved = db.rawQuery("SELECT id FROM pacts WHERE id = ?", arrayOf(requestKey)).use { it.moveToFirst() }
        if (alreadySaved) return@transaction
        require(title.isNotBlank() && standard.isNotBlank() && responsibility.isNotBlank()) { "请填写名称、完成标准和违约责任。" }
        require(title.length <= 120 && standard.length <= 4000 && responsibility.length <= 4000 && notes.length <= 4000) { "内容过长，请简化后保存。" }
        if (!recurring) {
            require(due > now()) { "任务截止时间必须晚于现在。" }
            require(penaltyDue > due) { "责任截止时间必须晚于任务截止时间。" }
        } else require(penaltyHours in 1..720) { "责任期限请填写 1～720 小时。" }
        val p = Pact(requestKey, title.trim(), standard.trim(), if (recurring) 0 else due,
            responsibility.trim(), if (recurring) 0 else penaltyDue, recurring, penaltyHours, now(), notes = notes.trim())
        write(db, "pacts", p.id, p.json(), true)
        event(db, p, "created", details(p), p.created)
    }
    private fun makePenalty(db: SQLiteDatabase, p: Pact, occurred: Long, note: String) {
        // A short-term contract has exactly one responsibility, even after repeated taps.
        if (!p.recurring) {
            check(p.status == "open") { "这份合约已经处理过了。" }
            write(db, "pacts", p.id, p.copy(status = "breached").json())
        }
        val r = Responsibility(id(), p.id, p.title, p.responsibility,
            if (p.recurring) occurred + p.penaltyHours.toLong() * HOUR_MS else p.penaltyDue, occurred)
        write(db, "responsibilities", r.id, r.json(), true)
        event(db, p, "breach", note, occurred, r.id, reason = note)
    }
    // Deadline never overrides a manual decision. It only controls reminders/amendment.
    // Marker and every responsibility commit in one SQLite transaction.
    fun reviewSettled(date: String): Boolean = history(readableDatabase).any { it.id == "review:$date" }
    fun settleReview(date: String, pactId: String, groups: List<List<ReviewEvent>>, reason: String) = synchronized(ReviewDataLock.lock) { transaction { db ->
        if (history(db).any { it.id == "review:$date" }) return@transaction
        require(groups.size == 3)
        if(groups.any { it.isNotEmpty() }) {
            require(reason.isNotBlank()) { "请填写违约原因" }
            val p = pact(one(db, "pacts", pactId))
            check(p.recurring && p.status == "open") { "请选择生效的长期合约" }
            groups.forEachIndexed { i, events -> if(events.isNotEmpty()) makePenalty(db, p, now(),
                "$date ${listOf("上午", "下午", "晚上")[i]}：" + reason.trim() + "\n" + events.joinToString("；") { "${it.title} ${reviewTime(it.start)}–${reviewTime(it.end)}" }.take(900)) }
        }
        write(db, "history", "review:$date", PactEvent("review:$date", pactId, "", "review_settled", "每日核对", date, now(), clock()).json(), true)
    }
    }
    fun decideTask(pactId: String, fulfilled: Boolean, reason: String = "", objective: Boolean = false) = transaction { db ->
        val p = pact(one(db, "pacts", pactId))
        check(p.status == "open") { "这份合约已经处理或停用。" }
        if (fulfilled) {
            if (!p.recurring) write(db, "pacts", p.id, p.copy(status = "fulfilled").json())
            else {
                val repeated = liveOutcomeEvents(history(db)).any {
                    it.pactId == p.id && it.kind == "rule_fulfilled" && it.actual == now()
                }
                check(!repeated) { "这一分钟已经登记过履约，请勿重复点击。" }
            }
            event(db, p, if (p.recurring) "rule_fulfilled" else "fulfilled",
                "已履约", now())
        } else {
            require(reason.isNotBlank()) { "请填写违约原因。" }
            require(reason.length <= 4000) { "原因最多 4000 字。" }
            if (objective) {
                if (!p.recurring) write(db, "pacts", p.id, p.copy(status = "breached").json())
                event(db, p, "breach", reason.trim(), now(), reason = reason.trim(), objective = true)
            } else makePenalty(db, p, now(), reason.trim())
        }
    }
    fun decidePenalty(penaltyId: String, completed: Boolean, reason: String = "") = transaction { db ->
        val r = penalty(one(db, "responsibilities", penaltyId))
        val p = pact(one(db, "pacts", r.pactId))
        check(r.status == "open") { "这项责任已经结清；失信后不能补履行。" }
        if (!completed) {
            require(reason.isNotBlank()) { "请填写失信原因。" }
            require(reason.length <= 4000) { "原因最多 4000 字。" }
            write(db, "responsibilities", r.id, r.copy(status = "lost").json())
            event(db, p, "lost", reason.trim(), now(), r.id, reason = reason.trim())
        } else {
            write(db, "responsibilities", r.id, r.copy(status = "done").json())
            event(db, p, "responsibility_done", "责任已完成", now(), r.id)
        }
    }
    fun withdrawOutcome(eventId: String) = transaction { db ->
        val snapshot = readSnapshot(db)
        val index = OutcomeIndex(snapshot)
        val target = index.outcomesById[eventId]
        check(target != null && index.canWithdraw(target)) { "这条记录不能撤回，或已撤回。" }
        val p = index.pactsById.getValue(target.pactId)
        val related = if (target.penaltyId.isEmpty()) listOf(target) else snapshot.events.filter {
            it.id == target.id || it.penaltyId == target.penaltyId
        }
        check(related.all { it.pactId == p.id && it.kind in listOf("fulfilled", "rule_fulfilled", "breach", "responsibility_done") }) {
            "关联记录不能撤回。"
        }
        // Explicit undo of a mistaken decision. Only the validated event IDs are deleted.
        // DDL and data changes share this transaction; failure restores the protection too.
        db.execSQL("DROP TRIGGER history_no_delete")
        related.forEach { e ->
            check(db.delete("history", "id = ?", arrayOf(e.id)) == 1) { "撤回失败。" }
        }
        if (target.penaltyId.isNotEmpty()) {
            check(db.delete("responsibilities", "id = ?", arrayOf(target.penaltyId)) == 1) { "撤回处罚失败。" }
        }
        if (!p.recurring) write(db, "pacts", p.id, p.copy(status = "open").json())
        db.execSQL("CREATE TRIGGER history_no_delete BEFORE DELETE ON history BEGIN SELECT RAISE(ABORT, 'History is append-only'); END")
    }
    fun amend(pactId: String, standard: String, due: Long, responsibility: String, penaltyDue: Long, reason: String) = transaction { db ->
        val p = pact(one(db, "pacts", pactId))
        require(!p.recurring && p.status == "open" && now() < p.due) { "仅未到期、未结清的短期合约可以提前修约。" }
        require(reason.isNotBlank() && standard.isNotBlank() && responsibility.isNotBlank()) { "请填写承诺、处罚和修约原因。" }
        require(standard.length <= 4000 && responsibility.length <= 4000 && reason.length <= 4000) { "内容最多 4000 字。" }
        require(due > now() && penaltyDue > due) { "任务截止须晚于现在，责任截止须晚于任务截止。" }
        val body = standard.trim()
        val updated = p.copy(title = body.lineSequence().first().take(120), standard = body, due = due,
            responsibility = responsibility.trim(), penaltyDue = penaltyDue)
        write(db, "pacts", p.id, updated.json())
        event(db, updated, "amended", "提前修约", now(), reason = reason.trim(), before = details(p), after = details(updated))
    }
    fun updateNotes(pactId: String, notes: String) = transaction { db ->
        val p = pact(one(db, "pacts", pactId))
        require(canEditNotes(p, clock())) { "仅生效中的长期合约或未到期、未结清的短期合约可编辑备注。" }
        require(notes.length <= 4000) { "备注最多 4000 字。" }
        write(db, "pacts", p.id, p.copy(notes = notes.trim()).json())
    }
    fun pauseRule(pactId: String, reason: String) = transaction { db ->
        val p = pact(one(db, "pacts", pactId))
        require(p.recurring && p.status == "open" && reason.isNotBlank()) { "请填写停用原因。" }
        write(db, "pacts", p.id, p.copy(status = "paused").json())
        event(db, p, "paused", "长期规则停止未来生效，既有处罚与记录保留。\n原因：$reason", now())
    }
}
