package com.vera.selfpact

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class NavigationSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("selfpact_navigation_v1", Context.MODE_PRIVATE)

    var showReview by mutableStateOf(prefs.getBoolean("showReview", true))
        private set

    fun updateShowReview(value: Boolean) {
        prefs.edit().putBoolean("showReview", value).apply()
        showReview = value
    }
}
