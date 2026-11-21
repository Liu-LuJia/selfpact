package com.vera.selfpact

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal const val EXTRA_WIDGET_ACTION = "selfpact_widget_action"
internal const val ACTION_WIDGET_REFRESH = "com.vera.selfpact.WIDGET_REFRESH"

internal data class WidgetItem(
    val id: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val due: Long
)

internal fun widgetItems(snapshot: PactSnapshot): List<WidgetItem> = buildList {
    snapshot.pacts.filter { it.status == "open" }.forEach { pact ->
        add(WidgetItem(
            pact.id, "task", pactCommitment(pact).lineSequence().firstOrNull().orEmpty(),
            if (pact.recurring) "长期" else "承诺 · ${widgetTime(pact.due)}",
            if (pact.recurring) Long.MAX_VALUE else pact.due
        ))
    }
    snapshot.responsibilities.filter { it.status == "open" }.forEach { responsibility ->
        add(WidgetItem(
            responsibility.id, "penalty", responsibility.text,
            "责任 · ${widgetTime(responsibility.due)}", responsibility.due
        ))
    }
}.sortedWith(compareBy<WidgetItem> { it.due }.thenBy { it.title })

internal fun widgetCountLabel(count: Int): String = if (count == 0) "已清空" else "$count 项待处理"

private fun widgetTime(value: Long): String = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

internal class WidgetAppearanceStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    var mode by mutableStateOf(prefs.getString(KEY_MODE, "app") ?: "app")
        private set
    var transparency by mutableStateOf(prefs.getInt(KEY_TRANSPARENCY, 20).coerceIn(0, 100))
        private set

    fun updateMode(value: String) {
        mode = value
        prefs.edit().putString(KEY_MODE, value).apply()
        SelfPactWidget.updateAll(app)
    }

    fun updateTransparency(value: Int) {
        transparency = value.coerceIn(0, 100)
        prefs.edit().putInt(KEY_TRANSPARENCY, transparency).apply()
        SelfPactWidget.updateAll(app)
    }

    companion object {
        const val PREFS = "selfpact_widget_v1"
        const val KEY_MODE = "mode"
        const val KEY_TRANSPARENCY = "transparency"
    }
}

@androidx.compose.runtime.Composable
internal fun WidgetAppearanceSettings(a: AppearanceStore) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = androidx.compose.runtime.remember { WidgetAppearanceStore(context) }
    SoftCard(a) {
        Text("桌面组件", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        val modes = listOf("app", "light", "dark")
        ChoiceRow(listOf("跟随 App", "日间", "夜间"), modes.indexOf(settings.mode).coerceAtLeast(0)) {
            settings.updateMode(modes[it])
        }
        Column {
            Text("透明度 · ${settings.transparency}%", style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
            Slider(
                value = settings.transparency.toFloat(),
                onValueChange = { settings.updateTransparency(it.roundToInt()) },
                valueRange = 0f..100f,
                steps = 19
            )
        }
    }
}

class SelfPactWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_WIDGET_REFRESH) {
            super.onReceive(context, intent)
            return
        }
        val pending = goAsync()
        SelfPactWidget.updateAll(context) { pending.finish() }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        SelfPactWidget.requestUpdate(context, ids) { pending.finish() }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        onUpdate(context, manager, intArrayOf(id))
    }
}

class SelfPactWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = SelfPactWidgetFactory(
        applicationContext,
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    )
}

private class SelfPactWidgetFactory(
    private val context: Context, private val widgetId: Int
) : RemoteViewsService.RemoteViewsFactory {
    private var items: List<WidgetItem> = emptyList()
    private var colors = SelfPactWidget.colors(context)

    override fun onCreate() = refresh()
    override fun onDataSetChanged() = refresh()
    override fun onDestroy() { items = emptyList() }
    override fun getCount(): Int = items.size
    override fun getViewAt(position: Int): RemoteViews? {
        val item = items.getOrNull(position) ?: return null
        return widgetRow(context, item, colors)
    }
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = items.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()
    override fun hasStableIds(): Boolean = false

    private fun refresh() {
        try {
            items = widgetItems(PactRepository.shared(context).snapshot())
            colors = SelfPactWidget.colors(context)
            // Old launchers can reload the adapter without reapplying the widget header.
            SelfPactWidget.refreshHeader(context, widgetId)
        } catch (e: Exception) {
            Log.e("SelfPactWidget", "Cannot reload widget items; keeping the previous list", e)
        }
    }
}

private fun fillIntent(item: WidgetItem, action: String) = Intent().apply {
    putExtra(EXTRA_WIDGET_ACTION, action)
    putExtra(PactNotifications.EXTRA_KIND, item.kind)
    putExtra(PactNotifications.EXTRA_ID, item.id)
    data = Uri.parse("selfpact://widget/$action/${item.kind}/${item.id}")
}

private fun widgetRow(context: Context, item: WidgetItem, colors: SelfPactWidget.WidgetColors): RemoteViews {
    return RemoteViews(context.packageName, R.layout.selfpact_widget_row).apply {
        setTextViewText(R.id.widget_item_title, item.title)
        setTextViewText(R.id.widget_item_subtitle, item.subtitle)
        setTextColor(R.id.widget_item_title, colors.text)
        setTextColor(R.id.widget_item_subtitle, if (item.due < System.currentTimeMillis()) colors.accent else colors.muted)
        setInt(R.id.widget_item_positive, "setColorFilter", colors.muted)
        setInt(R.id.widget_item_negative, "setColorFilter", colors.muted)
        setContentDescription(R.id.widget_item_positive, if (item.kind == "task") "履约" else "完成")
        setContentDescription(R.id.widget_item_negative, if (item.kind == "task") "违约" else "失信")
        setOnClickFillInIntent(R.id.widget_item_body, fillIntent(item, "detail"))
        setOnClickFillInIntent(R.id.widget_item_positive, fillIntent(item, if (item.kind == "task") "fulfilled" else "completed"))
        setOnClickFillInIntent(R.id.widget_item_negative, fillIntent(item, if (item.kind == "task") "breach" else "lost"))
    }
}

internal object SelfPactWidget {
    internal data class WidgetColors(val dark: Boolean, val text: Int, val muted: Int, val panel: Int, val accent: Int, val alpha: Int)
    // All widget writes must use the same queue. Otherwise an older provider update
    // can arrive after a newer repository/refresh update and overwrite its count.
    private val executor = Executors.newSingleThreadExecutor()

    fun updateAll(context: Context, onComplete: (() -> Unit)? = null) =
        requestUpdate(context, null, onComplete)

    fun requestUpdate(context: Context, ids: IntArray? = null, onComplete: (() -> Unit)? = null) {
        val app = context.applicationContext
        executor.execute {
            try {
                val manager = AppWidgetManager.getInstance(app)
                val targets = ids ?: manager.getAppWidgetIds(ComponentName(app, SelfPactWidgetProvider::class.java))
                // Re-read committed data when this job runs, not when it is queued.
                if (targets.isNotEmpty()) update(app, manager, targets)
            } catch (e: Exception) {
                Log.e("SelfPactWidget", "Cannot update widget; keeping its previous content", e)
            } finally {
                onComplete?.invoke()
            }
        }
    }

    private fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        // One snapshot supplies both the header and the collection on Android 12+.
        val items = widgetItems(PactRepository.shared(context).snapshot())
        ids.forEach { id -> manager.updateAppWidget(id, views(context, id, items)) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
        }
    }

    fun refreshHeader(context: Context, id: Int) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        val app = context.applicationContext
        executor.execute {
            try {
                val manager = AppWidgetManager.getInstance(app)
                if (id !in manager.getAppWidgetIds(ComponentName(app, SelfPactWidgetProvider::class.java))) return@execute
                // Read now instead of queuing a count that could already be obsolete.
                val count = widgetItems(PactRepository.shared(app).snapshot()).size
                val header = RemoteViews(app.packageName, R.layout.selfpact_widget)
                header.setTextViewText(R.id.widget_count, widgetCountLabel(count))
                manager.partiallyUpdateAppWidget(id, header)
            } catch (e: Exception) {
                Log.e("SelfPactWidget", "Cannot update widget header", e)
            }
        }
    }

    internal fun colors(context: Context): WidgetColors {
        val prefs = context.getSharedPreferences(WidgetAppearanceStore.PREFS, Context.MODE_PRIVATE)
        val appearance = context.getSharedPreferences("selfpact_appearance_v1", Context.MODE_PRIVATE)
        val widgetMode = prefs.getString(WidgetAppearanceStore.KEY_MODE, "app") ?: "app"
        val appMode = appearance.getString("mode", "system") ?: "system"
        val requested = if (widgetMode == "app") appMode else widgetMode
        val dark = when (requested) {
            "dark" -> true
            "light" -> false
            else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
        val accent = runCatching { Color.parseColor(appearance.getString("hex", "#527F93")) }.getOrDefault(Color.rgb(82, 127, 147))
        val transparency = prefs.getInt(WidgetAppearanceStore.KEY_TRANSPARENCY, 20).coerceIn(0, 100)
        return WidgetColors(
            dark,
            if (dark) Color.rgb(238, 240, 242) else Color.rgb(39, 44, 49),
            if (dark) Color.rgb(173, 180, 187) else Color.rgb(91, 101, 110),
            if (dark) Color.rgb(18, 18, 18) else Color.WHITE,
            accent,
            ((100 - transparency) * 2.55f).roundToInt()
        )
    }

    internal fun views(context: Context, id: Int, items: List<WidgetItem>): RemoteViews {
        val count = items.size
        val colors = colors(context)
        val views = RemoteViews(context.packageName, R.layout.selfpact_widget)
        views.setInt(R.id.widget_background, "setColorFilter", colors.panel)
        views.setInt(R.id.widget_background, "setImageAlpha", colors.alpha)
        views.setTextColor(R.id.widget_count, colors.text)
        views.setInt(R.id.widget_add, "setColorFilter", colors.muted)
        views.setInt(R.id.widget_refresh, "setColorFilter", colors.muted)
        views.setTextColor(R.id.widget_empty, colors.muted)
        views.setTextViewText(R.id.widget_count, widgetCountLabel(count))
        views.setViewVisibility(R.id.widget_empty, if (count == 0) View.VISIBLE else View.GONE)
        views.setOnClickPendingIntent(R.id.widget_count, launchIntent(context))
        views.setOnClickPendingIntent(R.id.widget_add, createIntent(context))
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshIntent(context))
        views.setEmptyView(R.id.widget_list, R.id.widget_empty)
        views.setPendingIntentTemplate(R.id.widget_list, actionTemplate(context, id))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val collection = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(false)
                .setViewTypeCount(1)
            items.forEachIndexed { index, item ->
                collection.addItem(index.toLong(), widgetRow(context, item, colors))
            }
            views.setRemoteAdapter(R.id.widget_list, collection.build())
        } else {
            val serviceIntent = Intent(context, SelfPactWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse("selfpact://widget/list/$id")
            }
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
        }
        return views
    }

    private fun launchIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 7700, Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun createIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 7701, Intent(context, MainActivity::class.java).apply {
            action = "com.vera.selfpact.WIDGET_CREATE"
            putExtra(EXTRA_WIDGET_ACTION, "create")
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun refreshIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 7702, Intent(context, SelfPactWidgetProvider::class.java).setAction(ACTION_WIDGET_REFRESH),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun actionTemplate(context: Context, id: Int): PendingIntent = PendingIntent.getActivity(
        context, 7800 + id, Intent(context, MainActivity::class.java).apply {
            action = "com.vera.selfpact.WIDGET_ACTION"
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    )
}
