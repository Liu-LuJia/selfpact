package com.vera.selfpact

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray

internal fun normalizeSettlementItems(values: List<String>): List<String> =
    values.map(String::trim).filter(String::isNotEmpty).distinct().take(20)

internal fun canAddSettlementItem(existing: List<String>, value: String): Boolean {
    val item = value.trim()
    return item.isNotEmpty() && item.length <= 30 && item !in SettlementChecklistStore.BUILT_INS &&
        item !in existing && existing.size < 20
}

internal class SettlementChecklistStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("selfpact_settlement_items_v1", Context.MODE_PRIVATE)
    var custom by mutableStateOf(load())
        private set
    val items: List<String> get() = BUILT_INS + custom

    fun add(value: String): Boolean {
        val item = value.trim()
        if (!canAddSettlementItem(custom, item)) return false
        custom = custom + item
        save()
        return true
    }

    fun remove(value: String) {
        custom = custom.filterNot { it == value }
        save()
    }

    private fun load(): List<String> = runCatching {
        val array = JSONArray(prefs.getString("custom", "[]"))
        normalizeSettlementItems(buildList { for (i in 0 until array.length()) add(array.getString(i)) })
    }.getOrDefault(emptyList())

    private fun save() {
        prefs.edit().putString("custom", JSONArray(custom).toString()).apply()
    }

    companion object { val BUILT_INS = listOf("承诺", "责任") }
}

@Composable
internal fun SettlementChecklistPage(a: AppearanceStore, store: SettlementChecklistStore) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    SoftCard(a) {
        store.items.forEach { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (item !in SettlementChecklistStore.BUILT_INS) {
                    TextButton(onClick = { store.remove(item) }) { Text("删除") }
                }
            }
        }
        if (adding) {
            EntryField("新项目", input, true, { input = it.take(30); error = "" }, single = true)
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { adding = false; input = ""; error = "" }) { Text("取消") }
                FilledTonalButton(onClick = {
                    if (store.add(input)) { input = ""; adding = false; error = "" }
                    else error = "名称为空、重复，或项目数量已满。"
                }, enabled = input.isNotBlank(), shape = MaterialTheme.shapes.medium) { Text("添加") }
            }
        } else TextButton(onClick = { adding = true }) { Text("添加项目") }
    }
}

@Composable
internal fun SettlementChecklistDialog(
    store: SettlementChecklistStore, defer: () -> Unit, complete: () -> Unit
) {
    var checked by remember(store.items) { mutableStateOf(emptySet<String>()) }
    val items = store.items
    PactDialogFrame(onDismissRequest = defer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBubble(PactIcons.Clock, 30.dp)
            Text("结算提醒", style = MaterialTheme.typography.titleLarge)
        }
        items.forEach { item ->
            Row(Modifier.fillMaxWidth().clickable {
                checked = if (item in checked) checked - item else checked + item
            }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = item in checked, onCheckedChange = { selected ->
                    checked = if (selected) checked + item else checked - item
                })
                Text(item, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = defer) { Text("稍后") }
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(onClick = complete, enabled = checked.size == items.size,
                shape = MaterialTheme.shapes.medium) { Text("结算") }
        }
    }
}
