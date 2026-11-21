package com.vera.selfpact

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun NotificationSettings(a: AppearanceStore, foreground: Boolean) {
    val context = LocalContext.current
    val store = remember { NotificationSettingsStore(context) }
    var revision by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(foreground) { if (foreground) { revision++; PactNotifications.requestSync(context) } }
    val options = remember(revision) { store.read() }
    val permission = remember(revision) { PactNotifications.allowed(context) }
    val precise = remember(revision) { PactNotifications.exactAllowed(context) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        revision++; PactNotifications.requestSync(context)
    }
    fun change(action: () -> Unit) {
        try { action(); revision++; error = "" } catch (e: Exception) { error = e.message ?: "设置未保存。" }
    }
    fun openSettings(intent: Intent) {
        try { context.startActivity(intent) } catch (_: Exception) { error = "请在手机设置中打开自约的通知与提醒权限。" }
    }
    SoftCard(a) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("系统通知", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Switch(checked = options.enabled, onCheckedChange = { enabled ->
                change { store.setEnabled(enabled) }
                if (enabled && Build.VERSION.SDK_INT >= 33 && !PactNotifications.allowed(context)) {
                    permissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            })
        }
        if (options.enabled) {
            listOf(Triple("task", "承诺到期", options.tasks), Triple("penalty", "处罚到期", options.penalties),
                Triple("settlement", "结算时间", options.settlement)).forEach { (kind, label, enabled) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, PactNotifications.channel(kind)))
                    }) { Text("横幅设置") }
                    Switch(checked = enabled, onCheckedChange = { value -> change { store.setKind(kind, value) } })
                }
            }
            if (permission) {
                val manager = context.getSystemService(NotificationManager::class.java)
                val blocked = listOf("task" to options.tasks, "penalty" to options.penalties, "settlement" to options.settlement)
                    .any { (kind, enabled) -> enabled && manager.getNotificationChannel(PactNotifications.channel(kind))?.importance == NotificationManager.IMPORTANCE_NONE }
                if (blocked) Muted("部分通知类别已被系统关闭。")
            }
            val statusColor = MaterialTheme.colorScheme.primary
            Text(listOfNotNull(
                if (permission) "通知权限已开启" else "通知权限未开启",
                if (Build.VERSION.SDK_INT >= 31) { if (precise) "准时提醒已允许" else "准时提醒未允许" } else null
            ).joinToString(" · "), color = statusColor, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth())
            if (!permission || !precise) Row(Modifier.fillMaxWidth()) {
                if (!permission) TextButton(onClick = {
                    openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text("打开通知权限") }
                if (!precise && Build.VERSION.SDK_INT >= 31) TextButton(onClick = {
                    openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                }) { Text("允许准时提醒") }
            }
            if (!precise) Muted("未允许准时提醒时，通知可能延后。")
        } else Muted("开启承诺、处罚与结算通知。")
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}
