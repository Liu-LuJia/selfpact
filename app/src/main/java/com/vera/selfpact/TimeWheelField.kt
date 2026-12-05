package com.vera.selfpact

import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimeWheelField(
    label: String,
    minuteOfDay: Int,
    onChange: (Int) -> Unit,
    enabled: Boolean = true,
    dateButton: (@Composable () -> Unit)? = null
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            dateButton?.invoke()
            TextButton(onClick = { expanded = !expanded }, enabled = enabled) {
                Icon(PactIcons.Clock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(clockLabel(minuteOfDay))
            }
        }
        if (expanded && enabled) TimeWheels(minuteOfDay, onChange)
    }
}

@Composable
internal fun TimeWheels(minuteOfDay: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        WheelColumn("小时", 23, minuteOfDay / 60) { onChange(it * 60 + minuteOfDay % 60) }
        Text(":", style = MaterialTheme.typography.titleMedium)
        WheelColumn("分钟", 59, minuteOfDay % 60) { onChange(minuteOfDay / 60 * 60 + it) }
    }
}

@Composable
private fun WheelColumn(label: String, last: Int, selected: Int, onChange: (Int) -> Unit) {
    val listener by rememberUpdatedState(onChange)
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    key(dark) {
        AndroidView(
            modifier = Modifier.width(88.dp).height(144.dp),
            factory = { context ->
                val theme = if (dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light
                NumberPicker(ContextThemeWrapper(context, theme)).apply {
                    minValue = 0
                    maxValue = last
                    displayedValues = Array(last + 1) { String.format(Locale.ROOT, "%02d", it) }
                    wrapSelectorWheel = true
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    contentDescription = label
                    setOnValueChangedListener { _, _, newValue -> listener(newValue) }
                }
            },
            update = { if (it.value != selected) it.value = selected }
        )
    }
}
