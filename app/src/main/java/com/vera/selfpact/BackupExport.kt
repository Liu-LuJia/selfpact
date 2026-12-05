package com.vera.selfpact

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val EXPORT_CATEGORIES = listOf("fulfilled", "breach", "amended", "lost")
private val exportLabels = mapOf("fulfilled" to "履约", "breach" to "违约", "amended" to "修约", "lost" to "失信")
private val exportTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private enum class PrefType { STRING, BOOLEAN, INT, LONG, FLOAT }
private val backupPreferences = mapOf(
    "selfpact_appearance_v1" to mapOf("mode" to PrefType.STRING, "hex" to PrefType.STRING,
        "fontScale" to PrefType.FLOAT, "spacing" to PrefType.FLOAT, "radius" to PrefType.FLOAT,
        "balancedReview" to PrefType.BOOLEAN),
    "selfpact_rules_v1" to mapOf("text" to PrefType.STRING),
    "selfpact_reminder_v1" to mapOf("enabled" to PrefType.BOOLEAN, "startMinute" to PrefType.INT,
        "endMinute" to PrefType.INT),
    "selfpact_notifications_v1" to mapOf("enabled" to PrefType.BOOLEAN, "task" to PrefType.BOOLEAN,
        "penalty" to PrefType.BOOLEAN, "settlement" to PrefType.BOOLEAN,
        "taskSince" to PrefType.LONG, "penaltySince" to PrefType.LONG),
    "selfpact_widget_v1" to mapOf("mode" to PrefType.STRING, "transparency" to PrefType.INT),
    "selfpact_settlement_items_v1" to mapOf("custom" to PrefType.STRING)
)

internal fun createLocalBackup(context: Context, repo: PactRepository): String {
    val root = JSONObject(repo.backupJson())
    val preferences = JSONObject()
    backupPreferences.forEach { (name, keys) ->
        val values = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
        val saved = JSONObject()
        keys.forEach { (key, _) -> if (values.containsKey(key)) saved.put(key, values[key]) }
        preferences.put(name, saved)
    }
    root.put("preferences", preferences)
    // Save daily snapshots and manual decisions as well. Folder grants are device-specific
    // and intentionally excluded; the user must authorize the folders on the new device.
    val review = JSONObject()
    context.getSharedPreferences("daily_review", Context.MODE_PRIVATE).all.forEach { (key, value) ->
        if (key != "plan" && key != "actual" && value is String) review.put(key, value)
    }
    root.put("dailyReview", review)
    return root.toString(2)
}

internal fun restoreLocalBackup(context: Context, repo: PactRepository, text: String): BackupImportResult {
    val root = JSONObject(text)
    val result = repo.importBackupJson(text)
    val preferences = root.optJSONObject("preferences")
    if (preferences != null) backupPreferences.forEach { (name, keys) ->
        val saved = preferences.optJSONObject(name) ?: return@forEach
        val edit = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        keys.forEach { (key, type) -> if (saved.has(key) && !saved.isNull(key)) when (type) {
            PrefType.STRING -> edit.putString(key, saved.getString(key))
            PrefType.BOOLEAN -> edit.putBoolean(key, saved.getBoolean(key))
            PrefType.INT -> edit.putInt(key, saved.getInt(key))
            PrefType.LONG -> edit.putLong(key, saved.getLong(key))
            PrefType.FLOAT -> edit.putFloat(key, saved.getDouble(key).toFloat())
        } }
        check(edit.commit()) { "部分设置未能恢复。" }
    }
    root.optJSONObject("dailyReview")?.let { saved ->
        val edit = context.getSharedPreferences("daily_review", Context.MODE_PRIVATE).edit()
        saved.keys().forEach { key ->
            if ((key.startsWith("plan_") || key.startsWith("actual_") ||
                    key.startsWith("marks_") || key == "refresh_minutes" || key == "pact") &&
                !saved.isNull(key)) edit.putString(key, saved.getString(key))
        }
        check(edit.commit()) { "核对快照恢复失败。" }
    }
    PactNotifications.requestSync(context)
    ReviewDailyScheduler.schedule(context)
    SelfPactWidget.updateAll(context)
    return result
}

internal fun formatRecordExport(snapshot: PactSnapshot, categories: Set<String>, markdown: Boolean): String {
    val rows = projectRecords(snapshot).filter { it.category in categories }.sortedBy { it.time }
    fun time(value: Long) = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).format(exportTimeFormatter)
    fun lines(record: PactRecord): List<Pair<String, String>> = buildList {
        add("承诺" to recordCardTitle(record))
        if (record.notes.isNotBlank()) add("备注" to record.notes)
        when (record.category) {
            "breach" -> {
                if (record.reason.isNotBlank()) add("原因" to record.reason)
                if (record.objective) add("客观" to "是")
                if (record.penaltyText.isNotBlank()) add("责任" to record.penaltyText)
            }
            "lost" -> {
                if (record.reason.isNotBlank()) add("违约原因" to record.reason)
                if (record.penaltyText.isNotBlank()) add("责任" to record.penaltyText)
                if (record.lossReason.isNotBlank()) add("失信原因" to record.lossReason)
            }
            "amended" -> {
                if (record.before.isNotBlank()) add("原约定" to record.before)
                if (record.after.isNotBlank()) add("新约定" to record.after)
                if (record.reason.isNotBlank()) add("原因" to record.reason)
                if (record.legacyDetail.isNotBlank()) add("内容" to record.legacyDetail)
            }
        }
    }
    return buildString {
        if (markdown) append("# 自约记录\n\n") else append("自约记录\n\n")
        if (rows.isEmpty()) append("没有符合筛选条件的记录。\n")
        rows.forEachIndexed { index, record ->
            val heading = "${time(record.time)} · ${exportLabels.getValue(record.category)}"
            if (markdown) append("## $heading\n\n") else append("${index + 1}. $heading\n")
            lines(record).forEach { (label, value) ->
                val normalized = value.trim().replace("\r\n", "\n")
                if (markdown) append("- **$label：** ${normalized.replace("\n", "  \n  ")}\n")
                else append("$label：${normalized.replace("\n", "\n  ")}\n")
            }
            append('\n')
        }
    }.trimEnd() + "\n"
}

@Composable
internal fun LocalDataSettings(a: AppearanceStore) {
    val context = LocalContext.current
    val app = context.applicationContext
    val repo = remember { PactRepository.shared(app) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pendingText by remember { mutableStateOf("") }
    var exportDialog by rememberSaveable { mutableStateOf(false) }
    var markdown by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(EXPORT_CATEGORIES.toSet()) }

    fun finish(text: String) { busy = false; message = text }
    fun write(uri: Uri?, success: String) {
        if (uri == null) { busy = false; return }
        val content = pendingText
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
                        ?: error("无法写入所选文件。")
                }
                finish(success)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { finish(e.message ?: "文件保存失败。") }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        write(it, "备份已保存。")
    }
    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        write(it, "TXT 记录已导出。")
    }
    val mdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) {
        write(it, "Markdown 记录已导出。")
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("无法读取所选文件。")
                    restoreLocalBackup(app, repo, text)
                }
                finish(buildString {
                    append("已恢复 ${result.pacts} 份合约、${result.responsibilities} 项责任和 ${result.events} 条历史记录。")
                    if (result.skippedExisting > 0) append(" 已保留当前 ${result.skippedExisting} 份已有合约。")
                    append(" 重新打开 App 后，恢复的外观与设置会全部生效。")
                })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { finish(e.message ?: "恢复失败，原数据未被覆盖。") }
        }
    }

    SoftCard(a) {
        Text("本地数据", style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                busy = true
                scope.launch {
                    try {
                        pendingText = withContext(Dispatchers.IO) { createLocalBackup(app, repo) }
                        backupLauncher.launch("自约备份_${fileDate()}.json")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { finish(e.message ?: "生成备份失败。") }
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("创建备份") }
            TextButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                enabled = !busy, modifier = Modifier.weight(1f)) { Text("恢复备份") }
            TextButton(onClick = { exportDialog = true }, enabled = !busy,
                modifier = Modifier.weight(1f)) { Text("导出记录") }
        }
    }

    if (exportDialog) PactDialogFrame(onDismissRequest = { if (!busy) exportDialog = false }) {
        Text("导出记录", style = MaterialTheme.typography.titleLarge)
        ChoiceRow(listOf("TXT", "Markdown"), if (markdown) 1 else 0) { markdown = it == 1 }
        Column {
            EXPORT_CATEGORIES.forEach { category ->
                Row(Modifier.fillMaxWidth().clickable {
                    chosen = if (category in chosen) chosen - category else chosen + category
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = category in chosen, onCheckedChange = { checked ->
                        chosen = if (checked) chosen + category else chosen - category
                    })
                    Text(exportLabels.getValue(category))
                }
            }
        }
        PactDialogActions {
            TextButton(onClick = { exportDialog = false }, enabled = !busy) { Text("取消") }
            FilledTonalButton(onClick = {
                busy = true
                scope.launch {
                    try {
                        pendingText = withContext(Dispatchers.IO) {
                            formatRecordExport(repo.snapshot(), chosen, markdown)
                        }
                        exportDialog = false
                        if (markdown) mdLauncher.launch("自约记录_${fileDate()}.md")
                        else txtLauncher.launch("自约记录_${fileDate()}.txt")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { finish(e.message ?: "生成记录文件失败。") }
                }
            }, enabled = !busy && chosen.isNotEmpty(), shape = MaterialTheme.shapes.medium) {
                Text(if (busy) "生成中…" else "选择保存位置")
            }
        }
    }
    if (message.isNotEmpty()) PactAlertDialog(
        onDismissRequest = { message = "" }, title = { Text("本地数据") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { message = "" }) { Text("知道了") } }
    )
}

private fun fileDate(): String = Instant.now().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
