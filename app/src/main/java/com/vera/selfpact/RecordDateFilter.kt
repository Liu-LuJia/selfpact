package com.vera.selfpact

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Picker values are UTC dates; event timestamps are filtered by the user's local date. */
internal fun recordInDateRange(time: Long, start: Long?, end: Long?, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (start == null || end == null) return true
    val day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay()
    return day in start..end
}

internal fun recordCardTitle(record: PactRecord): String {
    if (record.category != "amended") return record.title
    val first = record.after.lineSequence().firstOrNull().orEmpty()
    return when {
        first.startsWith("承诺：") -> first.removePrefix("承诺：").trim().ifEmpty { record.title }
        first.startsWith("标准：") -> first.removePrefix("标准：").trim().ifEmpty { record.title }
        else -> record.title
    }
}

private fun rangeLabel(start: Long?, end: Long?): String {
    if (start == null) return "全部"
    if (end == null) return LocalDate.ofEpochDay(start).format(DateTimeFormatter.ofPattern("yy.MM.dd")) + "—结束日期"
    val a = LocalDate.ofEpochDay(start)
    val b = LocalDate.ofEpochDay(end)
    val format = DateTimeFormatter.ofPattern("yy.MM.dd")
    return if (start == end) a.format(format) else "${a.format(format)}—${b.format(format)}"
}

@Composable
internal fun RecordRangeButton(start: Long?, end: Long?, open: () -> Unit) {
    FilledTonalButton(onClick = open, shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface, .08f),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        Text("${rangeLabel(start, end)} ▾", style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordRangeDialog(start: Long?, end: Long?, close: () -> Unit, apply: (Long?, Long?) -> Unit) {
    fun millis(day: Long?) = day?.let { LocalDate.ofEpochDay(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    fun day(millis: Long?) = millis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
    val state = rememberDateRangePickerState(initialSelectedStartDateMillis = millis(start), initialSelectedEndDateMillis = millis(end))
    DatePickerDialog(onDismissRequest = close, shape = MaterialTheme.shapes.large,
        colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        confirmButton = {
            TextButton(enabled = state.selectedStartDateMillis != null && state.selectedEndDateMillis != null,
                onClick = { apply(day(state.selectedStartDateMillis), day(state.selectedEndDateMillis)) }) { Text("确定") }
        }, dismissButton = {
            Row {
                TextButton(onClick = { apply(null, null) }) { Text("全部") }
                TextButton(onClick = close) { Text("取消") }
            }
        }) {
        DateRangePicker(state = state, modifier = Modifier.fillMaxWidth().height(440.dp),
            title = { Text("日期范围", modifier = Modifier.padding(start = 24.dp, top = 12.dp), style = MaterialTheme.typography.titleMedium) },
            headline = { Text(rangeLabel(day(state.selectedStartDateMillis), day(state.selectedEndDateMillis)),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) },
            showModeToggle = true,
            colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface))
    }
}
