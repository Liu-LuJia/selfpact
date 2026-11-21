package com.vera.selfpact

import android.app.Activity
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import java.time.LocalDate

class TimeBricksAuthorizationTest {
    private fun clickText(text:String) {
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline=System.currentTimeMillis()+10000
        while(System.currentTimeMillis()<deadline) {
            val nodes=automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text).orEmpty()
            val button=nodes.firstOrNull{it.text?.toString()==text && it.isClickable}
            if(button!=null && button.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
            Thread.sleep(100)
        }
        error("Missing authorization button: $text")
    }
    private fun awaitResult(expected:Int) {
        val deadline=System.currentTimeMillis()+10000
        while(ApiAuthorizationProbeActivity.resultCodeForTest==null && System.currentTimeMillis()<deadline)Thread.sleep(100)
        assertEquals(expected,ApiAuthorizationProbeActivity.resultCodeForTest)
    }
    @Test fun differentSignatureDenialThenExplicitReadGrant() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("manualAuth")=="true")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="com.vera.selfpact.apitest.manual")
        assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED,context.checkSelfPermission(TimeBricksIdentity.PERMISSION))
        val api=TimeBricksApiDataSource(context)
        try{api.readDay(LocalDate.now());fail("Missing permission must reject")}catch(_:SecurityException){}
        ActivityScenario.launch(ApiAuthorizationProbeActivity::class.java).use { scenario ->
            scenario.onActivity{it.requestAccess()};clickText("拒绝");awaitResult(Activity.RESULT_CANCELED)
            try{api.readDay(LocalDate.now());fail("Denial must not grant")}catch(_:SecurityException){}
            scenario.onActivity{it.requestAccess()};clickText("允许只读访问");awaitResult(Activity.RESULT_OK)
            val result=api.readDay(LocalDate.now())
            assertEquals(LocalDate.now(),result.date)
            android.util.Log.i("SelfPactApiTest","Different certificate Activity Result read grant: ${result.events.size} events")
            // Still no signature permission: success comes exclusively from the prefix URI read grant.
            assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED,context.checkSelfPermission(TimeBricksIdentity.PERMISSION))
        }
    }
}
