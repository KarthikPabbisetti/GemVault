package com.example.gemvault.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object GemVaultWidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun requestUpdateAll(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            runCatching { FocusStreakWidget().updateAll(appContext) }
            runCatching { UsageSummaryWidget().updateAll(appContext) }
        }
    }
}
