package com.vera.selfpact

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
internal fun DeadlineInput(label: String, value: Long, enabled: Boolean, onChange: (Long) -> Unit) {
    val local = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
    var editing by rememberSaveable { mutableStateOf(false) }
    val day = local.toLocalDate()
    val year = if (day.year == LocalDate.now().year) "" else "${day.year}年"
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { editing = true }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text("$year${day.monthValue}月${day.dayOfMonth}日  ${clockLabel(local.hour * 60 + local.minute)}",
            style = MaterialTheme.typography.bodyLarge)
        Icon(PactIcons.Chevron, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    if (!editing) return

    var epochDay by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var minutes by rememberSaveable { mutableIntStateOf(local.hour * 60 + local.minute) }
    var calendarOpen by rememberSaveable { mutableStateOf(false) }
    val selected = LocalDate.ofEpochDay(epochDay)
    PactDialogFrame(onDismissRequest = { editing = false }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("日期", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            FilledTonalButton(onClick = { calendarOpen = true }) {
                Text("${selected.year}年${selected.monthValue}月${selected.dayOfMonth}日")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(clockLabel(minutes), style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary)
        }
        TimeWheels(minutes) { minutes = it }
        PactDialogActions {
            TextButton(onClick = { editing = false }) { Text("取消") }
            Button(onClick = {
                val midnight = selected.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                onChange(combineDateAndTime(midnight, minutes / 60, minutes % 60))
                editing = false
            }) { Text("确定") }
        }
    }
    if (calendarOpen) DeadlineCalendar(epochDay, { calendarOpen = false }) { epochDay = it }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeadlineCalendar(epochDay: Long, close: () -> Unit, onDate: (Long) -> Unit) {
    // Material date pickers use UTC midnight for the selected calendar day.
    val initial = remember { LocalDate.ofEpochDay(epochDay)
        .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    val state = rememberDatePickerState(initialSelectedDateMillis = initial)
    val colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
    DatePickerDialog(onDismissRequest = { close() }, shape = MaterialTheme.shapes.large,
        tonalElevation = 0.dp, colors = colors,
        confirmButton = { TextButton(enabled = state.selectedDateMillis != null, onClick = {
            state.selectedDateMillis?.let { millis ->
                val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                onDate(day.toEpochDay())
            }
            close()
        }) { Text("确定") } },
        dismissButton = { TextButton(onClick = { close() }) { Text("取消") } }) {
        DatePicker(state = state, title = null, showModeToggle = false, colors = colors)
    }
}
