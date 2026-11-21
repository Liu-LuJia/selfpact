package com.vera.selfpact

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Debug-only test host. Never launches authorization without the explicit isolated-test guard. */
class ApiAuthorizationProbeActivity:ComponentActivity() {
    private val request=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        resultCodeForTest=result.resultCode
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName.startsWith("com.vera.selfpact.apitest"))
    }
    fun requestAccess(){resultCodeForTest=null;request.launch(TimeBricksApiDataSource.authorizationIntent())}
    companion object {@Volatile var resultCodeForTest:Int?=null}
}
