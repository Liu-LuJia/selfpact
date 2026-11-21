package com.vera.selfpact

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

@Composable
internal fun LedgerApp(a: AppearanceStore, foreground: Boolean, notificationOpen: NotificationOpen? = null) {
    val context = LocalContext.current.applicationContext
    val repo = remember { PactRepository.shared(context) }
    val navigation = remember { NavigationSettings(context) }
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<PactSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(0) }
    var rangeStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var rangeEnd by rememberSaveable { mutableStateOf<Long?>(null) }
    var rangeDialog by rememberSaveable { mutableStateOf(false) }
    var todayTab by rememberSaveable { mutableStateOf(0) }
    var handledNotification by rememberSaveable { mutableStateOf<Long?>(null) }
    var dialog by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf("") }
    var expandedId by rememberSaveable { mutableStateOf("") }
    var now by remember { mutableStateOf(minuteNow()) }
    var settlementDeferred by remember { mutableStateOf(false) }
    BackHandler(enabled = expandedId.isNotEmpty() && dialog.isEmpty()) { expandedId = "" }
    BackHandler(enabled = (page in 3..4 || page in 6..10) && dialog.isEmpty()) { page = if(page==8)6 else 2 }
    LaunchedEffect(foreground) {
        if (foreground) {
            settlementDeferred = false
            while (true) { now = minuteNow(); delay(10_000) }
        }
    }
    val reminders = remember { SettlementReminderStore(context) }
    val checklist = remember { SettlementChecklistStore(context) }
    LaunchedEffect(foreground, now, dialog, busy, data, error, reminders.enabled, reminders.start, reminders.end,
        notificationOpen, handledNotification, settlementDeferred) {
        val currentTime = minuteNow()
        if (settlementPopupDue(foreground, settlementDeferred, reminders.isDue(currentTime)) &&
            (notificationOpen == null || notificationOpen.token == handledNotification) &&
            dialog.isEmpty() && !busy && data != null && error == null) {
            dialog = "settlement"
        }
    }
    LaunchedEffect(notificationOpen, data, busy, dialog) {
        val open = notificationOpen
        val current = data
        if (open != null && open.token != handledNotification && current != null && !busy && dialog.isEmpty()) {
            handledNotification = open.token
            page = 0; expandedId = ""
            if (open.kind == "settlement") {
                settlementDeferred = false
                dialog = "settlement"
            } else if (open.kind == "create") {
                dialog = "create"
            } else if (open.kind in listOf("fulfilled", "completed", "breach", "lost")) {
                val taskAction = open.kind in listOf("fulfilled", "breach")
                todayTab = if (taskAction) 0 else 1
                val available = if (taskAction) current.pacts.any { it.id == open.id && it.status == "open" }
                    else current.responsibilities.any { it.id == open.id && it.status == "open" }
                if (available) {
                    selectedId = open.id
                    dialog = if (open.kind in listOf("fulfilled", "completed")) "confirm_${open.kind}" else open.kind
                } else error = "这项内容已经处理，请刷新桌面组件。"
            } else if (open.kind == "detail") {
                val pact = current.pacts.any { it.id == open.id }
                val penalty = current.responsibilities.any { it.id == open.id }
                if (pact || penalty) {
                    todayTab = if (pact) 0 else 1
                    selectedId = open.id
                    dialog = "detail"
                } else error = "没有找到这项内容。"
            } else {
                todayTab = if (open.kind == "penalty") 1 else 0
                val exists = if (open.kind == "task") current.pacts.any { it.id == open.id }
                    else current.responsibilities.any { it.id == open.id }
                if (open.id.isNotEmpty() && exists) { selectedId = open.id; dialog = "detail" }
            }
        }
    }
    LaunchedEffect(repo) {
        repo.changes.collect {
            try { data = withContext(Dispatchers.IO) { repo.snapshot() } } catch (e: CancellationException) { throw e } catch (e: Exception) { error = "读取失败，未覆盖原数据。\n${e.message}" }
        }
    }
    fun submit(action: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; dialog = ""; expandedId = "" } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "操作未成功，请重试。" }
            finally { busy = false }
        }
    }
    fun onAction(action: String, id: String) {
        if (busy) return
        selectedId = id
        when (action) {
            "fulfilled" -> submit { repo.decideTask(id, true) }
            "completed" -> submit { repo.decidePenalty(id, true) }
            "withdraw" -> submit { repo.withdrawOutcome(id) }
            else -> { expandedId = ""; dialog = action }
        }
    }
    fun toggle(id: String) { if (!busy) expandedId = if (expandedId == id) "" else id }
    LaunchedEffect(page, navigation.showReview) {
        if (page !in 0..10 || (page == 5 && !navigation.showReview)) page = 0
    }
    val titles = listOf("合约", "记录", "设置")
    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp, 2.dp)) {
                (if (navigation.showReview) listOf(0, 5, 1, 2) else listOf(0, 1, 2)).forEach { index ->
                    val title = if (index == 5) "核对" else titles[index]
                    TextButton(onClick = { page = index; expandedId = "" },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (page == index || ((page in 3..4 || page in 6..10) && index == 2)) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            contentColor = if (page == index || ((page in 3..4 || page in 6..10) && index == 2)) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )) { Text(title, style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }) { padding ->
        key(page) {
            if(page == 5) Box(Modifier.fillMaxSize().padding(padding)) { DailyReviewScreen(foreground,a.balancedReview) } else Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy((8 * a.spacing).dp)) {
                PactPageHeader(
                    title = when (page) { 3 -> "规则"; 4 -> "结算项目"; 6 -> "外观主题"; 7 -> "通知提醒"; 8 -> "小组件外观"; 9 -> "数据管理"; 10 -> "核对来源"; else -> titles.getOrElse(page) { "合约" } },
                    onBack = if (page in 3..4 || page in 6..10) ({ page = if(page==8)6 else 2 }) else null
                ) {
                    if (page == 1) RecordRangeButton(rangeStart, rangeEnd) { rangeDialog = true }
                    if (page == 0) IconButton(onClick = { onAction("create", "") }, enabled = !busy && data != null,
                        modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
                            .semantics { contentDescription = "新建承诺或继续草稿" }) {
                        Icon(PactIcons.Add, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                val current = data
                if (current == null) {
                    Muted("正在读取本地记录…")
                    TextButton(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            try { data = withContext(Dispatchers.IO) { repo.snapshot() } } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message }
                            finally { busy = false }
                        }
                    }) { Text("重新读取") }
                } else when (page) {
                    0 -> ActivePacts(a, current, now, busy, expandedId, ::toggle, ::onAction, todayTab) { todayTab = it }
                    1 -> EventList(a, current, busy, expandedId, ::toggle, ::onAction, rangeStart, rangeEnd)
                    2 -> SettingsPage(a) { page = it }
                }
                if (page == 3) RulesPage(a)
                if (page == 4) SettlementChecklistPage(a, checklist)
                if (page == 6) AppearanceSettingsPage(a) { page=8 }
                if (page == 7) { NotificationSettings(a, foreground); SettlementReminderSettings(a, reminders) }
                if (page == 8) WidgetAppearanceSettings(a)
                if (page == 9) LocalDataSettings(a)
                if (page == 10) ReviewSourceSettings(a, navigation)
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    if (rangeDialog) RecordRangeDialog(rangeStart, rangeEnd, { rangeDialog = false }) { start, end ->
        rangeStart = start; rangeEnd = end; rangeDialog = false; expandedId = ""
    }
    val selected = data?.pacts?.find { it.id == selectedId }
    val responsibility = data?.responsibilities?.find { it.id == selectedId }
    if (dialog == "create") {
        NewPactWizard(busy, close = { if (!busy) dialog = "" }) { title, due, penalty, penaltyDue, longTerm, hours, requestKey, notes ->
            submit {
                repo.create(title, title, due, penalty, penaltyDue, longTerm, hours, requestKey, notes)
                context.getSharedPreferences("selfpact_new_pact_draft", Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
    } else if (dialog == "notes" && selected != null) {
        NotesEditor(selected, busy, { if (!busy) dialog = "" }) { notes ->
            submit { repo.updateNotes(selected.id, notes) }
        }
    } else if (dialog == "amend" && selected != null) {
        ContractEditor(selected, busy, { if (!busy) dialog = "" }) { standard, due, penalty, penaltyDue, reason ->
            submit { repo.amend(selected.id, standard, due, penalty, penaltyDue, reason) }
        }
    } else if (dialog == "record_detail") {
        val record = data?.let { projectRecords(it).find { row -> row.key == selectedId } }
        if (record != null) RecordDetail(record) { dialog = "" }
    } else if (dialog == "detail") {
        DetailDialog(selected, responsibility, data ?: PactSnapshot(), now, busy, { dialog = "" }, ::onAction)
    } else if (dialog in listOf("confirm_fulfilled", "confirm_completed")) {
        val completingTask = dialog == "confirm_fulfilled"
        PactAlertDialog(
            onDismissRequest = { if (!busy) dialog = "" },
            glyph = PactIcons.Check,
            title = { Text(if (completingTask) "确认履约？" else "确认完成责任？") },
            text = { Text(if (completingTask) selected?.let(::pactCommitment).orEmpty() else responsibility?.text.orEmpty()) },
            confirmButton = {
                FilledTonalButton(onClick = {
                    val target = selectedId
                    submit {
                        if (completingTask) repo.decideTask(target, true)
                        else repo.decidePenalty(target, true)
                    }
                }, enabled = !busy, shape = MaterialTheme.shapes.medium) {
                    Text(if (busy) "处理中…" else "确认")
                }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }, enabled = !busy) { Text("取消") } }
        )
    } else if (dialog in listOf("breach", "lost", "pause")) {
        val action = dialog
        ActionConfirmation(action, busy, { if (!busy) dialog = "" }) { reason, objective ->
            val target = selectedId
            submit {
                when (action) {
                    "breach" -> repo.decideTask(target, false, reason, objective)
                    "lost" -> repo.decidePenalty(target, false, reason)
                    "pause" -> repo.pauseRule(target, reason)
                    else -> throw IllegalStateException("无法识别的操作。")
                }
            }
        }
    }
    if (dialog == "settlement") SettlementChecklistDialog(
        checklist,
        defer = {
            settlementDeferred = true
            PactNotifications.dismissSettlementNotification(context)
            dialog = ""
        },
        complete = {
            reminders.complete(System.currentTimeMillis())
            settlementDeferred = true
            dialog = ""
        }
    )
    if (error != null) PactAlertDialog(onDismissRequest = { error = null }, title = { Text("请检查") },
        text = { Text(error.orEmpty()) }, confirmButton = { TextButton(onClick = { error = null }) { Text("知道了") } })
}

@Composable
private fun ActivePacts(a: AppearanceStore, data: PactSnapshot, now: Long, busy: Boolean,
                        expanded: String, toggle: (String) -> Unit, onAction: (String, String) -> Unit, tab: Int, onTab: (Int) -> Unit) {
    ChoiceRow(listOf("承诺", "责任"), tab) { onTab(it); toggle("") }
    if (tab == 0) {
        val items = data.pacts.filter { it.status == "open" }.sortedBy { if (it.recurring) Long.MAX_VALUE else it.due }
        if (items.isEmpty()) SoftCard(a) { Muted("暂无待履约承诺") }
        items.forEach { p -> key(p.id) { PactCard(a, p, now, busy, expanded == p.id, { toggle(p.id) }, onAction) } }
    } else {
        val items = data.responsibilities.filter { it.status == "open" }.sortedBy { it.due }
        if (items.isEmpty()) SoftCard(a) { Muted("暂无待履行责任") }
        items.forEach { r -> key(r.id) { PenaltyCard(a, r, now, busy, expanded == r.id, { toggle(r.id) }, onAction) } }
    }
}

private data class CardAction(val icon: ImageVector, val label: String, val action: () -> Unit)

@Composable
private fun CompactCard(a: AppearanceStore, title: String, subtitle: String, due: Boolean,
                        expanded: Boolean, busy: Boolean, toggle: () -> Unit, actions: List<CardAction>) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(if (due) colors.primaryContainer else colors.surface)
            .clickable(enabled = !busy, onClick = toggle)
            .padding(horizontal = (12 * a.spacing).dp, vertical = (10 * a.spacing).dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (due) colors.onPrimaryContainer else colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = if (due) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        if (expanded) CardActions(busy, toggle, actions)
    }
}

@Composable
private fun BoxScope.CardActions(busy: Boolean, toggle: () -> Unit, actions: List<CardAction>) {
    val colors = MaterialTheme.colorScheme
    val overlay = lerp(colors.surface, colors.primaryContainer, .65f)
    Row(Modifier.matchParentSize().background(overlay.copy(alpha = .97f)).clickable(enabled = !busy, onClick = toggle)
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            actions.forEach { item ->
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                    .clickable(enabled = !busy, onClick = item.action).padding(vertical = 4.dp)
                    .semantics { contentDescription = item.label }, horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconBubble(item.icon, 24.dp)
                    Text(item.label, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1)
                }
            }
        }
}

@Composable
private fun PactCard(a: AppearanceStore, p: Pact, now: Long, busy: Boolean, expanded: Boolean, toggle: () -> Unit, onAction: (String, String) -> Unit) {
    val actions = buildList {
        add(CardAction(PactIcons.Description, "详情") { onAction("detail", p.id) })
        if (p.status == "open") {
            if (!p.recurring && now < p.due) add(CardAction(PactIcons.Edit, "修约") { onAction("amend", p.id) })
            add(CardAction(PactIcons.Check, "履约") { onAction("fulfilled", p.id) })
            add(CardAction(PactIcons.Cancel, "违约") { onAction("breach", p.id) })
        }
    }
    val subtitle = when (p.status) {
        "fulfilled" -> "履约"; "breached" -> "已违约"; "paused" -> "已停用"
        else -> if (p.recurring) "长期生效" else "截止 ${pactTime(p.due)}"
    }
    CompactCard(a, p.title, subtitle, !p.recurring && p.status == "open" && now >= p.due, expanded, busy, toggle, actions)
}

@Composable
private fun PenaltyCard(a: AppearanceStore, r: Responsibility, now: Long, busy: Boolean, expanded: Boolean, toggle: () -> Unit, onAction: (String, String) -> Unit) {
    val actions = buildList {
        add(CardAction(PactIcons.Description, "详情") { onAction("detail", r.id) })
        if (r.status == "open") {
            add(CardAction(PactIcons.Check, "完成") { onAction("completed", r.id) })
            add(CardAction(PactIcons.Cancel, "失信") { onAction("lost", r.id) })
        }
    }
    CompactCard(a, r.text, "截止 ${pactTime(r.due)}",
        now >= r.due, expanded, busy, toggle, actions)
}

@Composable
private fun DetailDialog(p: Pact?, r: Responsibility?, data: PactSnapshot, now: Long, busy: Boolean, close: () -> Unit, onAction: (String, String) -> Unit) {
    PactAlertDialog(onDismissRequest = close, title = { Text("详情") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (p != null) {
                DetailBubble("承诺", pactCommitment(p))
                if (p.notes.isNotBlank()) DetailBubble("备注", p.notes)
                if (canEditNotes(p, now)) TextButton(onClick = { onAction("notes", p.id) }, enabled = !busy) { Text("编辑备注") }
                if (!p.recurring) DetailBubble("承诺截止", pactTime(p.due))
                DetailBubble("处罚", p.responsibility)
                DetailBubble(if (p.recurring) "处罚期限" else "处罚截止",
                    if (p.recurring) "违约后 ${p.penaltyHours} 小时" else pactTime(p.penaltyDue))
                if (p.recurring && p.status == "open") TextButton(onClick = { onAction("pause", p.id) }, enabled = !busy) { Text("停用") }
                if (!p.recurring && p.status == "open" && now < p.due) TextButton(onClick = { onAction("amend", p.id) }, enabled = !busy) { Text("修约") }
            }
            if (r != null) {
                DetailBubble("处罚", r.text)
                DetailBubble("关联承诺", r.title)
                DetailBubble("处罚截止", pactTime(r.due))
                DetailBubble("违约原因", breachReason(data, r.id).ifBlank { "未记录" })
                val notes = data.events.lastOrNull { it.kind == "breach" && it.penaltyId == r.id }?.notes.orEmpty()
                if (notes.isNotBlank()) DetailBubble("备注", notes)
            }
        }
    }, confirmButton = { FilledTonalButton(onClick = close, shape = MaterialTheme.shapes.medium) { Text("关闭") } })
}

private fun recordLabel(category: String): String = when (category) {
    "fulfilled" -> "履约"; "lost" -> "失信"; "amended" -> "修约"; else -> "违约"
}

@Composable
private fun EventList(a: AppearanceStore, data: PactSnapshot, busy: Boolean,
                      expanded: String, toggle: (String) -> Unit, onAction: (String, String) -> Unit, rangeStart: Long?, rangeEnd: Long?) {
    var tab by rememberSaveable { mutableStateOf(4) }
    ChoiceRow(listOf("全部", "履约", "违约", "修约", "失信"), tab) { tab = it; toggle("") }
    val allRows = remember(data) { projectRecords(data) }
    val category = listOf("", "fulfilled", "breach", "amended", "lost")[tab]
    val rows = allRows.filter { (tab == 0 || it.category == category) && recordInDateRange(it.time, rangeStart, rangeEnd) }
    if (rows.isEmpty()) SoftCard(a) { Muted("暂无记录") }
    rows.forEach { r -> key(r.key) {
        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
            SoftCard(a, onClick = if (busy) null else ({ toggle(r.key) })) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(recordCardTitle(r), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(recordLabel(r.category), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                Muted(pactTime(r.time))
            }
            if (expanded == r.key) {
                val actions = buildList {
                    add(CardAction(PactIcons.Description, "详情") { onAction("record_detail", r.key) })
                    if (r.withdrawable) add(CardAction(PactIcons.Undo, "撤回") { onAction("withdraw", r.outcomeId) })
                }
                CardActions(busy, { toggle(r.key) }, actions)
            }
        }
    } }
}

@Composable
private fun RecordFacts(r: PactRecord) {
    if (r.category == "amended") {
        if (r.before.isNotBlank()) DetailBubble("原约定", r.before)
        if (r.after.isNotBlank()) DetailBubble("更改后", r.after)
        if (r.reason.isNotBlank()) DetailBubble("修约原因", r.reason)
        if (r.legacyDetail.isNotBlank()) DetailBubble("修约详情", r.legacyDetail)
    } else {
        if (r.reason.isNotBlank()) DetailBubble("违约原因", r.reason)
        if (r.objective) DetailBubble("判定", "客观 · 免罚")
        if (r.penaltyText.isNotBlank()) {
            DetailBubble("处罚", r.penaltyText)
            r.penaltyDue?.let { DetailBubble("处罚截止", pactTime(it)) }
            DetailBubble("责任状态", when (r.penaltyStatus) {
                "done" -> "处罚已完成"
                "lost", "late" -> "已失信"
                else -> "处罚待完成"
            })
        }
        if (r.lossReason.isNotBlank()) DetailBubble("失信原因", r.lossReason)
        if (r.corrected) Muted("此条曾在旧版本更正，原经过保留。")
    }
}

@Composable
private fun RecordDetail(r: PactRecord, close: () -> Unit) {
    PactAlertDialog(onDismissRequest = close, title = { Text(recordLabel(r.category), fontWeight = FontWeight.Bold) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DetailBubble("承诺", recordCardTitle(r))
            if (r.notes.isNotBlank()) DetailBubble("备注", r.notes)
            RecordFacts(r)
            DetailBubble("记录时间", pactTime(r.time))
        } },
        confirmButton = { FilledTonalButton(onClick = close, shape = MaterialTheme.shapes.medium) { Text("关闭") } })
}

@Composable
private fun ActionConfirmation(action: String, busy: Boolean, close: () -> Unit, confirm: (String, Boolean) -> Unit) {
    var text by rememberSaveable(action) { mutableStateOf("") }
    var objective by rememberSaveable(action) { mutableStateOf(false) }
    val title = when (action) { "breach" -> "违约原因"; "lost" -> "失信原因"; else -> "停用长期规则" }
    val message = when (action) {
        "breach" -> ""
        "lost" -> ""
        else -> "已有责任与记录保留。"
    }
    PactAlertDialog(onDismissRequest = { if (!busy) close() }, glyph = PactIcons.Cancel, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (message.isNotBlank()) Muted(message)
            EntryField("原因（必填）", text, !busy, { text = it.take(4000) })
            if (action == "breach") Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { objective = !objective },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = objective, onCheckedChange = { objective = it }, enabled = !busy)
                Text("客观")
            }
        }
    }, confirmButton = {
        FilledTonalButton(onClick = { confirm(text, objective) }, shape = MaterialTheme.shapes.medium, enabled = !busy && text.isNotBlank()) {
            Text(if (busy) "处理中…" else "确认")
        }
    }, dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimeChoice(label: String, value: Long, enabled: Boolean = true, onChange: (Long) -> Unit) {
    var showing by rememberSaveable { mutableStateOf(false) }
    BubbleChoice(label, pactTime(value), enabled) { showing = true }
    if (showing) {
        val initial = remember { Calendar.getInstance().apply { timeInMillis = value } }
        var date by rememberSaveable { mutableStateOf(value) }
        val time = rememberTimePickerState(initial.get(Calendar.HOUR_OF_DAY), initial.get(Calendar.MINUTE), true)
        PactDialogFrame(onDismissRequest = { showing = false }) {
            DeadlineInput(label, date, time, true) { date = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showing = false }) { Text("取消") }
                FilledTonalButton(onClick = {
                    onChange(combineDateAndTime(date, time.hour, time.minute)); showing = false
                }, shape = MaterialTheme.shapes.medium) { Text("确定") }
            }
        }
    }
}

@Composable
internal fun EntryField(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit, single: Boolean = false) {
    TextField(value = value, onValueChange = onChange, enabled = enabled, singleLine = single,
        label = { Text(label) }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.background,
            unfocusedContainerColor = MaterialTheme.colorScheme.background))
}

@Composable
private fun NotesEditor(p: Pact, busy: Boolean, close: () -> Unit, save: (String) -> Unit) {
    var notes by rememberSaveable(p.id) { mutableStateOf(p.notes) }
    PactAlertDialog(onDismissRequest = close, title = { Text("备注") },
        text = { EntryField("备注（选填）", notes, !busy, { notes = it.take(4000) }) },
        confirmButton = { FilledTonalButton(onClick = { save(notes) }, enabled = !busy,
            shape = MaterialTheme.shapes.medium) { Text(if (busy) "保存中…" else "保存") } },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } })
}

@Composable
private fun ContractEditor(
    editing: Pact, busy: Boolean, close: () -> Unit,
    save: (String, Long, String, Long, String) -> Unit
) {
    var standard by rememberSaveable(editing.id) { mutableStateOf(pactCommitment(editing)) }
    var text by rememberSaveable(editing.id) { mutableStateOf(editing.responsibility) }
    var due by rememberSaveable(editing.id) { mutableStateOf(editing.due) }
    var penaltyDue by rememberSaveable(editing.id) { mutableStateOf(editing.penaltyDue) }
    var reason by rememberSaveable(editing.id) { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !busy, dismissOnClickOutside = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PactPageHeader("修约", onBack = close, backEnabled = !busy)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    EntryField("承诺", standard, !busy, { standard = it.take(4000) })
                    DateTimeChoice("承诺截止", due, !busy) { due = it }
                    EntryField("处罚", text, !busy, { text = it.take(4000) })
                    DateTimeChoice("处罚截止", penaltyDue, !busy) { penaltyDue = it }
                    EntryField("修约原因", reason, !busy, { reason = it.take(4000) })
                    Muted("原约定与修约经过会保留。")
                }
                FilledTonalButton(onClick = { save(standard, due, text, penaltyDue, reason) },
                    enabled = !busy && standard.isNotBlank() && text.isNotBlank() && reason.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium) {
                    Text(if (busy) "保存中…" else "保存修约")
                }
            }
        }
    }
}
