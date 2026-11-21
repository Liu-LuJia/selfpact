package com.vera.selfpact

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettlementReminderSettings(a: AppearanceStore, reminders: SettlementReminderStore) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SoftCard(a) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("结算提醒", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Switch(checked = reminders.enabled, onCheckedChange = reminders::updateEnabled)
        }
        val nextDay = if (reminders.start > reminders.end) "次日 " else ""
        BubbleChoice("结算时段", "${clockLabel(reminders.start)} — $nextDay${clockLabel(reminders.end)}") { editing = true }
    }
    if (editing) {
        val start = rememberTimePickerState(reminders.start / 60, reminders.start % 60, true)
        val end = rememberTimePickerState(reminders.end / 60, reminders.end % 60, true)
        var selected by rememberSaveable { mutableStateOf(0) }
        var error by remember { mutableStateOf("") }
        PactDialogFrame(onDismissRequest = { editing = false }) {
            Text("结算时段", style = MaterialTheme.typography.titleLarge)
            val startMinute = start.hour * 60 + start.minute
            val endMinute = end.hour * 60 + end.minute
            ChoiceRow(listOf("开始 ${clockLabel(startMinute)}", "结束 ${clockLabel(endMinute)}"), selected) { selected = it }
            key(selected) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TimeInput(state = if (selected == 0) start else end)
            } }
            if (startMinute > endMinute) Muted("结束时间为次日。")
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { editing = false }) { Text("取消") }
                FilledTonalButton(onClick = {
                    if (startMinute == endMinute) error = "开始和结束时间不能相同。"
                    else { reminders.updateWindow(startMinute, endMinute); editing = false }
                }, shape = MaterialTheme.shapes.medium) { Text("保存") }
            }
        }
    }
}

private val defaultRules = """
履约与责任
履约：按约定完成承诺。
违约：承诺未按约定完成，需要写明原因。客观原因可以勾选“客观”，只纳入违约记录，不产生处罚；其他违约需承担约定责任。
失信：未履行约定责任，需要写明原因。失信后不能补履行，也不能在日常使用中删除失信记录。

手动判定
已履约或已违约可以撤回至未结算，不保留误触判定或撤回记录；已经产生失信的记录不可撤回。
承诺的履约、违约，以及责任的完成、失信，均由自己手动选择。截止时间用于提示与限制修约，不自动改变状态，无需填写实际完成时间。

修约
短期合约在截止之前、尚未结清时可以修约。修约保留变更前后内容、原因及时间，不能通过事后修改消除已经发生的违约。

长期合约
长期合约持续生效，每次履约或违约单独记录，用时间区分。履约统一显示“已履约”。非客观违约的责任期限，从登记违约时开始计算。停用只影响未来，已有责任和记录保留。

时间表与结算
时间表外置，由自己检查上午、下午、晚上的实际情况；可在结算时连续登记多次违反，每次分别记录原因和责任。
结算时检查承诺与责任。未来可增减结算检查项，移除检查项不移除历史记录或已产生的责任。
""".trimIndent()

@Composable
internal fun RulesPage(a: AppearanceStore) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("selfpact_rules_v1", Context.MODE_PRIVATE) }
    var saved by remember { mutableStateOf(prefs.getString("text", defaultRules).orEmpty()) }
    var editing by rememberSaveable { mutableStateOf(prefs.getBoolean("editing", false)) }
    var text by rememberSaveable { mutableStateOf(prefs.getString("draft", saved).orEmpty()) }
    var restore by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(text, editing) {
        prefs.edit().putString("draft", text).putBoolean("editing", editing).apply()
    }
    SoftCard(a) {
        if (editing) {
            EntryField("我的规则", text, true, { text = it.take(20_000) })
            Muted("修改规则不影响已有合约和记录。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { text = saved; editing = false }) { Text("取消") }
                TextButton(enabled = text.isNotBlank(), onClick = {
                    saved = text.trim(); text = saved
                    prefs.edit().putString("text", saved).apply(); editing = false
                }) { Text("保存规则") }
            }
        } else {
            Text(saved, style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { restore = true }) { Text("恢复默认") }
                TextButton(onClick = { text = saved; editing = true }) { Text("编辑规则") }
            }
        }
    }
    if (restore) PactAlertDialog(onDismissRequest = { restore = false }, title = { Text("恢复默认规则？") },
        text = { Text("替换规则文字，保留合约与记录。") },
        confirmButton = { TextButton(onClick = {
            saved = defaultRules; text = defaultRules
            prefs.edit().putString("text", defaultRules).apply(); restore = false
        }) { Text("恢复") } },
        dismissButton = { TextButton(onClick = { restore = false }) { Text("取消") } })
}

internal fun combineDateAndTime(date: Long, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
    timeInMillis = date
    set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeadlineInput(label: String, date: Long, time: TimePickerState, enabled: Boolean, onDate: (Long) -> Unit) {
    var keyboard by rememberSaveable { mutableStateOf(true) }
    var calendarOpen by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        TextButton(enabled = enabled, onClick = { calendarOpen = true }) {
            val day = pactTime(date).take(10)
            Text(day + if (day == pactTime(minuteNow()).take(10)) " · 今天 ▾" else " ▾")
        }
        if (keyboard) TimeInput(state = time) else TimePicker(state = time, layoutType = TimePickerLayoutType.Vertical)
        TextButton(onClick = { keyboard = !keyboard }, enabled = enabled, modifier = Modifier.align(Alignment.Start)) {
            Text(if (keyboard) "表盘" else "键盘")
        }
    }
    if (calendarOpen) {
        // Material date pickers use UTC midnight for the selected calendar day.
        val initial = remember { Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).toLocalDate()
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        val state = rememberDatePickerState(initialSelectedDateMillis = initial)
        val colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
        DatePickerDialog(onDismissRequest = { calendarOpen = false }, shape = MaterialTheme.shapes.large,
            tonalElevation = 0.dp, colors = colors,
            confirmButton = { TextButton(enabled = state.selectedDateMillis != null, onClick = {
                state.selectedDateMillis?.let { millis ->
                    val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    onDate(day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
                }
                calendarOpen = false
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { calendarOpen = false }) { Text("取消") } }) {
            DatePicker(state = state, title = null, showModeToggle = false, colors = colors)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewPactWizard(
    busy: Boolean, close: () -> Unit,
    save: (String, Long, String, Long, Boolean, Int, String, String) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val draft = remember { context.getSharedPreferences("selfpact_new_pact_draft", Context.MODE_PRIVATE) }
    val requestKey = rememberSaveable {
        draft.getString("requestKey", null) ?: UUID.randomUUID().toString().also {
            draft.edit().putString("requestKey", it).apply()
        }
    }
    val endToday = remember { combineDateAndTime(minuteNow(), 23, 59) }
    val initialDue = remember { draft.getLong("due", (minuteNow() + HOUR_MS).coerceAtMost(endToday)) }
    val initialPenalty = remember { draft.getLong("penaltyDue", endToday) }
    val taskCalendar = remember { Calendar.getInstance().apply { timeInMillis = initialDue } }
    val penaltyCalendar = remember { Calendar.getInstance().apply { timeInMillis = initialPenalty } }
    var step by rememberSaveable { mutableStateOf(draft.getInt("wizardStep", 1).coerceIn(1, 2)) }
    var title by rememberSaveable { mutableStateOf(draft.getString("title", "").orEmpty()) }
    var text by rememberSaveable { mutableStateOf(draft.getString("text", "").orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(draft.getString("notes", "").orEmpty()) }
    var longTerm by rememberSaveable { mutableStateOf(draft.getBoolean("longTerm", false)) }
    var hours by rememberSaveable { mutableStateOf(draft.getString("hours", "24").orEmpty()) }
    var date by rememberSaveable { mutableStateOf(initialDue) }
    var penaltyDate by rememberSaveable { mutableStateOf(initialPenalty) }
    var validation by remember { mutableStateOf("") }
    val taskTime = rememberTimePickerState(taskCalendar.get(Calendar.HOUR_OF_DAY), taskCalendar.get(Calendar.MINUTE), true)
    val penaltyTime = rememberTimePickerState(penaltyCalendar.get(Calendar.HOUR_OF_DAY), penaltyCalendar.get(Calendar.MINUTE), true)
    val due = combineDateAndTime(date, taskTime.hour, taskTime.minute)
    val penaltyDue = combineDateAndTime(penaltyDate, penaltyTime.hour, penaltyTime.minute)
    LaunchedEffect(title, text, notes, longTerm, hours, due, penaltyDue, step, busy) {
        if (!busy) draft.edit().putString("title", title).putString("standard", title)
            .putString("notes", notes).putString("text", text).putBoolean("longTerm", longTerm).putString("hours", hours)
            .putLong("due", due).putLong("penaltyDue", penaltyDue).putInt("wizardStep", step).apply()
    }
    fun goBack() { if (!busy) { if (step == 2) { step = 1; validation = "" } else close() } }
    PactDialogFrame(onDismissRequest = ::goBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !busy, dismissOnClickOutside = false)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (step == 1) "新建承诺" else "约定处罚", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f))
            Muted("$step / 2")
        }
        if (step == 1) {
            EntryField("承诺", title, !busy, { title = it.take(120) })
            EntryField("备注（选填）", notes, !busy, { notes = it.take(4000) })
            Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { longTerm = !longTerm },
                verticalAlignment = Alignment.CenterVertically) {
                Text("长期合约", modifier = Modifier.weight(1f))
                Switch(checked = longTerm, onCheckedChange = { longTerm = it }, enabled = !busy)
            }
            if (!longTerm) key("task-deadline") { DeadlineInput("承诺截止", date, taskTime, !busy) { date = it } }
        } else {
            EntryField("处罚", text, !busy, { text = it.take(4000) })
            if (longTerm) {
                EntryField("处罚期限（小时）", hours, !busy,
                    { hours = it.filter(Char::isDigit).take(3) }, single = true)
                Muted("登记违约后起算，1～720 小时。")
            } else key("penalty-deadline") {
                DeadlineInput("处罚截止", penaltyDate, penaltyTime, !busy) { penaltyDate = it }
            }
        }
        if (validation.isNotEmpty()) Text(validation, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = close, enabled = !busy) { Text("取消") }
            if (step == 2) TextButton(onClick = ::goBack, enabled = !busy) { Text("上一步") }
            FilledTonalButton(enabled = !busy, shape = MaterialTheme.shapes.medium, onClick = {
                validation = when {
                    title.isBlank() -> "请填写承诺。"
                    !longTerm && due <= minuteNow() -> "承诺截止须晚于现在。"
                    step == 2 && text.isBlank() -> "请填写处罚。"
                    step == 2 && longTerm && (hours.toIntOrNull() ?: 0) !in 1..720 -> "处罚期限请填写 1～720 小时。"
                    step == 2 && !longTerm && penaltyDue <= due -> "处罚截止须晚于承诺截止。"
                    else -> ""
                }
                if (validation.isEmpty()) {
                    if (step == 1) step = 2
                    else save(title, due, text, penaltyDue, longTerm, hours.toIntOrNull() ?: 24, requestKey, notes)
                }
            }) { Text(if (busy) "保存中…" else if (step == 1) "下一步" else "保存并生效") }
        }
    }
}
