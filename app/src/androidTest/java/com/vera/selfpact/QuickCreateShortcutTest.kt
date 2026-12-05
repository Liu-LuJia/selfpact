package com.vera.selfpact

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/** Run with the isolated selfpact.testApplicationId build; launches through the published intent. */
class QuickCreateShortcutTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun shortcutReentryKeepsFormAndSaveDoesNotConsumeMainDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.vera.selfpact.apitest")
        val shortcut = context.getSystemService(ShortcutManager::class.java).manifestShortcuts.single {
            it.id == "new_pact"
        }
        assertEquals("新建承诺", shortcut.shortLabel.toString())
        val launch = Intent(requireNotNull(shortcut.intent)).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertEquals(context.packageName, launch.component?.packageName)
        assertEquals(CreateShortcutEntryActivity::class.java.name, launch.component?.className)

        val prefs = context.getSharedPreferences("selfpact_new_pact_draft", Context.MODE_PRIVATE)
        val originalDraft = prefs.all.toMap()
        val title = "快捷创建 " + UUID.randomUUID()
        val repo = PactRepository.shared(context)
        context.startActivity(launch)
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(title)
        compose.onNodeWithText("长期合约").performClick()
        compose.onNodeWithText("下一步").performScrollTo().performClick()

        context.startActivity(launch)
        compose.onNodeWithText("约定处罚").assertIsDisplayed()
        compose.onNodeWithText("上一步").performScrollTo().performClick()
        compose.onNodeWithText(title).assertExists()
        compose.onNodeWithText("下一步").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("测试责任")
        compose.onNodeWithText("保存并生效").performScrollTo().performClick()
        compose.waitUntil(10_000) { repo.snapshot().pacts.any { it.title == title } }
        assertEquals(1, repo.snapshot().pacts.count { it.title == title })
        assertEquals(originalDraft, prefs.all)

        context.startActivity(launch)
        val cancelled = title + "-取消"
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(cancelled)
        compose.onNodeWithText("取消").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(repo.snapshot().pacts.any { it.title == cancelled })
        assertEquals(originalDraft, prefs.all)
    }
}
