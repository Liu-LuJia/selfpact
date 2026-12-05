package com.vera.selfpact

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var foreground by mutableStateOf(false)
    private var notificationOpen by mutableStateOf<NotificationOpen?>(null)
    private fun readNotification(intent: Intent?) {
        val widgetAction = intent?.getStringExtra(EXTRA_WIDGET_ACTION)
        if (widgetAction != null) {
            notificationOpen = NotificationOpen(
                widgetAction,
                intent.getStringExtra(PactNotifications.EXTRA_ID).orEmpty(),
                System.nanoTime()
            )
            intent.removeExtra(EXTRA_WIDGET_ACTION)
            intent.removeExtra(PactNotifications.EXTRA_KIND)
            intent.removeExtra(PactNotifications.EXTRA_ID)
            return
        }
        val kind = intent?.getStringExtra(PactNotifications.EXTRA_KIND) ?: return
        if (kind in listOf("task", "penalty", "settlement")) {
            notificationOpen = NotificationOpen(kind, intent.getStringExtra(PactNotifications.EXTRA_ID).orEmpty(), System.nanoTime())
            intent.removeExtra(PactNotifications.EXTRA_KIND)
            intent.removeExtra(PactNotifications.EXTRA_ID)
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); readNotification(intent)
    }
    override fun onResume() {
        super.onResume(); foreground = true
        PactNotifications.requestSync(applicationContext)
        ReviewDailyScheduler.schedule(applicationContext)
        SelfPactWidget.updateAll(applicationContext)
    }
    override fun onPause() { foreground = false; super.onPause() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PactNotifications.createChannels(applicationContext)
        readNotification(intent)
        setContent {
            val appearance = remember { AppearanceStore(applicationContext) }
            val systemDark = isSystemInDarkTheme()
            val dark = when (appearance.mode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }
            SideEffect {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(transparent)
                    else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(transparent)
                    else SystemBarStyle.light(transparent, transparent)
                )
            }
            SelfPactTheme(appearance, dark) { LedgerApp(appearance, foreground, notificationOpen) }
        }
    }
}

internal class AppearanceStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = context.getSharedPreferences("selfpact_appearance_v1", Context.MODE_PRIVATE)
    var mode by mutableStateOf(prefs.getString("mode", "system") ?: "system")
        private set
    var hex by mutableStateOf(prefs.getString("hex", "#527F93") ?: "#527F93")
        private set
    var fontScale by mutableStateOf(prefs.getFloat("fontScale", 1f).coerceIn(.85f, 1.3f))
        private set
    var spacing by mutableStateOf(prefs.getFloat("spacing", 1f).coerceIn(.8f, 1.25f))
        private set
    var radius by mutableStateOf(prefs.getFloat("radius", 16f).coerceIn(0f, 36f))
        private set
    var balancedReview by mutableStateOf(prefs.getBoolean("balancedReview", false))
        private set

    fun updateMode(value: String) { mode = value; prefs.edit().putString("mode", value).apply(); SelfPactWidget.updateAll(app) }
    fun updateHex(value: String) { hex = value; prefs.edit().putString("hex", value).apply(); SelfPactWidget.updateAll(app) }
    fun updateFontScale(value: Float) { fontScale = value; prefs.edit().putFloat("fontScale", value).apply() }
    fun updateSpacing(value: Float) { spacing = value; prefs.edit().putFloat("spacing", value).apply() }
    fun updateRadius(value: Float) { radius = value; prefs.edit().putFloat("radius", value).apply() }
    fun updateBalancedReview(value: Boolean) { balancedReview=value; prefs.edit().putBoolean("balancedReview",value).apply() }
    fun reset() {
        updateMode("system"); updateHex("#527F93"); updateFontScale(1f); updateSpacing(1f); updateRadius(16f)
        updateBalancedReview(false)
    }
}

private fun parseColor(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color(0xFF527F93))

// Retain the chosen hue while maintaining legible accent text on its background.
private fun readableAccent(source: Color, background: Color): Color {
    var result = source
    val target = if (background.luminance() < .5f) Color.White else Color.Black
    repeat(24) {
        val a = result.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        if (ratio >= 4.5f) return result
        result = lerp(result, target, .1f)
    }
    return result
}

@Composable
private fun SelfPactTheme(a: AppearanceStore, dark: Boolean, content: @Composable () -> Unit) {
    val background = if (dark) Color(0xFF000000) else Color(0xFFF5F6F8)
    val surface = if (dark) Color(0xFF191919) else Color.White
    val text = if (dark) Color(0xFFE8EAED) else Color(0xFF292E33)
    val muted = if (dark) Color(0xFFA7AFB7) else Color(0xFF626B74)
    val selected = lerp(surface, parseColor(a.hex), if (dark) .12f else .08f)
    val primary = readableAccent(parseColor(a.hex), surface)
    val onPrimary = if (primary.luminance() > .179f) Color.Black else Color.White
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = selected, onPrimaryContainer = readableAccent(primary, selected),
        secondary = primary, onSecondary = onPrimary,
        secondaryContainer = selected, onSecondaryContainer = readableAccent(primary, selected),
        background = background, onBackground = text,
        surface = surface, onSurface = text, onSurfaceVariant = muted,
        surfaceVariant = background,
        surfaceContainerLowest = surface, surfaceContainerLow = surface,
        surfaceContainer = surface, surfaceContainerHigh = surface, surfaceContainerHighest = background,
        surfaceTint = primary
    )
    fun style(size: Int, line: Int) = TextStyle(
        fontSize = (size * a.fontScale).sp, lineHeight = (line * a.fontScale).sp
    )
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(
            displayLarge = style(40, 46), headlineMedium = style(19, 26),
            headlineLarge = style(22, 28), headlineSmall = style(19, 26),
            titleLarge = style(17, 23), titleMedium = style(15, 21),
            bodyLarge = style(13, 19), bodyMedium = style(12, 18),
            bodySmall = style(11, 16), labelLarge = style(13, 19)
        ),
        shapes = Shapes(
            small = RoundedCornerShape((a.radius / 2).dp),
            medium = RoundedCornerShape(a.radius.dp),
            large = RoundedCornerShape(a.radius.dp)
        ),
        content = content
    )
}

@Composable
internal fun SoftCard(a: AppearanceStore, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = if (onClick == null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(a.radius.dp)).clickable(onClick = onClick), shape = RoundedCornerShape(a.radius.dp),
        color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shadowElevation = 0.dp
    ) {
        Column(Modifier.padding((12 * a.spacing).dp), verticalArrangement = Arrangement.spacedBy((6 * a.spacing).dp), content = content)
    }
}

@Composable
internal fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ChoiceRow(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, label ->
            TextButton(
                onClick = { choose(index) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = if (selected == index) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    contentColor = if (selected == index) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) { Text(label) }
        }
    }
}

@Composable
private fun SettingSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, label: String, onChange: (Float) -> Unit) {
    Column {
        Text("$title · $label", style = MaterialTheme.typography.bodyLarge)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SettingsLinkGroup(a: AppearanceStore, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = (12 * a.spacing).dp), content = content)
    }
}

@Composable
private fun SettingsLink(title:String,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick=onClick).heightIn(min=48.dp)
        .padding(horizontal=4.dp), verticalAlignment=Alignment.CenterVertically) {
        Text(title,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
        Icon(PactIcons.Chevron,contentDescription=null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingsPage(a: AppearanceStore, open:(Int)->Unit) {
    SettingsLinkGroup(a) {
        SettingsLink("外观主题"){open(6)}
    }
    SettingsLinkGroup(a) {
        SettingsLink("规则"){open(3)}
        SettingsLink("结算项目"){open(4)}
    }
    SettingsLinkGroup(a) { SettingsLink("通知提醒"){open(7)} }
    SettingsLinkGroup(a) { SettingsLink("核对来源"){open(10)} }
    SettingsLinkGroup(a) { SettingsLink("数据管理"){open(9)} }
}

@Composable
internal fun AppearanceSettingsPage(a: AppearanceStore, openWidgetAppearance:()->Unit) {
    var resetDialog by rememberSaveable { mutableStateOf(false) }
    var chooseColor by rememberSaveable { mutableStateOf(false) }
    SoftCard(a) {
        Text("外观", style = MaterialTheme.typography.titleLarge)
        Text("深浅模式", style = MaterialTheme.typography.bodyLarge)
        val modes = listOf("system", "light", "dark")
        ChoiceRow(listOf("跟随系统", "日间", "夜间"), modes.indexOf(a.mode)) { a.updateMode(modes[it]) }
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(MaterialTheme.shapes.small)
            .clickable { chooseColor=true }.padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("主题颜色",style=MaterialTheme.typography.bodyLarge,modifier=Modifier.weight(1f))
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(parseColor(a.hex))
                .border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(8.dp))
            Icon(PactIcons.Chevron,contentDescription="选择主题颜色",tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingSlider("字号", a.fontScale, .85f..1.3f, "${(a.fontScale * 100).roundToInt()}%", a::updateFontScale)
        SettingSlider("疏密", a.spacing, .8f..1.25f, "${(a.spacing * 100).roundToInt()}%", a::updateSpacing)
        SettingSlider("圆角", a.radius, 0f..36f, "${a.radius.roundToInt()} dp", a::updateRadius)
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{a.updateBalancedReview(!a.balancedReview)},
            verticalAlignment=Alignment.CenterVertically) {
            Text("双轨日程均衡",Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
            Checkbox(checked=a.balancedReview,onCheckedChange=a::updateBalancedReview)
        }
        TextButton(onClick = { resetDialog = true }) { Text("恢复默认外观") }
    }
    SettingsLinkGroup(a) { SettingsLink("小组件外观",openWidgetAppearance) }
    if(chooseColor)AppearanceColorPicker(a.hex,{chooseColor=false}){
        a.updateHex(it);chooseColor=false
    }
    if (resetDialog) PactAlertDialog(
        onDismissRequest = { resetDialog = false }, title = { Text("恢复默认外观？") },
        text = { Text("恢复默认外观，关闭双轨日程均衡。") },
        confirmButton = { TextButton(onClick = { a.reset(); resetDialog = false }) { Text("恢复") } },
        dismissButton = { TextButton(onClick = { resetDialog = false }) { Text("取消") } }
    )
}
