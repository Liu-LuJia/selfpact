package com.vera.selfpact

import android.os.Build
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises actual RemoteViews application, including launcher-style view reuse. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
class WidgetRenderingTest {
    @Test fun headerAndListChangeTogetherWhenTheLauncherReusesTheView() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val items = (1..4).map { WidgetItem("$it", "task", "承诺$it", "长期", Long.MAX_VALUE) }
        instrumentation.runOnMainSync {
            val parent = FrameLayout(context)
            val view = SelfPactWidget.views(context, 101, items.take(3)).apply(context, parent)
            val count = view.findViewById<TextView>(R.id.widget_count)
            val list = view.findViewById<ListView>(R.id.widget_list)
            assertEquals("3 项待处理", count.text.toString())
            assertEquals(3, list.adapter.count)
            for (size in listOf(4, 2, 0, 1)) {
                SelfPactWidget.views(context, 101, items.take(size)).reapply(context, view)
                assertEquals(if (size == 0) "已清空" else "$size 项待处理", count.text.toString())
                assertEquals(size, list.adapter.count)
            }
            val second = SelfPactWidget.views(context, 102, items).apply(context, parent)
            assertEquals("4 项待处理", second.findViewById<TextView>(R.id.widget_count).text.toString())
            assertEquals(4, second.findViewById<ListView>(R.id.widget_list).adapter.count)
        }
    }
}
