package com.vera.selfpact

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The launcher may clear its target task. Forward from an empty task to the reusable editor. */
class CreateShortcutEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, QuickCreateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

class QuickCreateActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val save = ViewModelProvider(this)[QuickCreateSave::class.java]
        setContent {
            val appearance = remember { AppearanceStore(applicationContext) }
            SelfPactTheme(appearance, appearance.useDarkTheme()) {
                if (save.finished) {
                    LaunchedEffect(Unit) { finishAndRemoveTask() }
                } else {
                    NewPactWizard(save.busy, close = ::finishAndRemoveTask, persistDraft = false, submit = save::submit)
                    save.error?.let { message ->
                        PactAlertDialog(onDismissRequest = save::dismissError, title = { Text("请检查") },
                            text = { Text(message) }, confirmButton = {
                                TextButton(onClick = save::dismissError) { Text("知道了") }
                            })
                    }
                }
            }
        }
    }
}

internal class QuickCreateSave : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var finished by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun dismissError() { error = null }

    fun submit(write: () -> Unit) {
        if (busy || finished) return
        busy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                finished = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "保存失败，请重试。"
            } finally {
                busy = false
            }
        }
    }
}
