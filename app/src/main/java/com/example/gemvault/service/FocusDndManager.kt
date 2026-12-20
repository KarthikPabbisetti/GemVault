package com.example.gemvault.service

import android.annotation.SuppressLint
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import androidx.annotation.RequiresApi
import com.example.gemvault.MainActivity

data class DndApplyResult(
    val applied: Boolean,
    val missingPermission: Boolean = false
)

/**
 * Manages Do Not Disturb during focus sessions without clobbering user Bedtime/manual rules:
 * - **API 35+ (Android 15/16)**: Registers a dedicated [AutomaticZenRule] ("GemVault Focus")
 *   with popup-suppressing [ZenPolicy] and toggles it via `setAutomaticZenRuleState`.
 * - **API 26–34**: Snapshots and restores the prior interruption filter safely.
 */
object FocusDndManager {

    private const val PREFS_NAME = "gemvault_dnd_prefs"
    private const val KEY_ZEN_RULE_ID = "zen_rule_id"
    private const val KEY_PRIOR_FILTER = "prior_interruption_filter"
    private const val KEY_HAS_PRIOR_FILTER = "has_prior_interruption_filter"
    private const val ZEN_CONDITION_URI = "condition://com.example.gemvault/focus_dnd"

    fun enableFocusDnd(context: Context): DndApplyResult {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            return DndApplyResult(applied = false, missingPermission = true)
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            applyApi35ZenRule(appContext, nm, active = true)
        } else {
            applyLegacyInterruptionFilter(appContext, nm)
        }
    }

    fun disableFocusDnd(context: Context) {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_HAS_PRIOR_FILTER)
                .apply()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            applyApi35ZenRule(appContext, nm, active = false)
        } else {
            restoreLegacyInterruptionFilter(appContext, nm)
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun applyApi35ZenRule(
        context: Context,
        nm: NotificationManager,
        active: Boolean
    ): DndApplyResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val conditionId = Uri.parse(ZEN_CONDITION_URI)
        var ruleId = prefs.getString(KEY_ZEN_RULE_ID, null)

        var existing = ruleId?.let { id -> runCatching { nm.getAutomaticZenRule(id) }.getOrNull() }
        if (existing != null && !existing.isEnabled && active) {
            runCatching { nm.removeAutomaticZenRule(ruleId!!) }
            prefs.edit().remove(KEY_ZEN_RULE_ID).apply()
            ruleId = null
            existing = null
        }
        if (existing == null && !active) {
            return DndApplyResult(applied = true)
        }

        if (existing == null) {
            val policy = ZenPolicy.Builder()
                .allowAlarms(true)
                .allowRepeatCallers(true)
                .hideAllVisualEffects()
                .build()

            val rule = AutomaticZenRule.Builder("GemVault Focus", conditionId)
                .setType(AutomaticZenRule.TYPE_IMMERSIVE)
                .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                .setZenPolicy(policy)
                .setConfigurationActivity(ComponentName(context, MainActivity::class.java))
                .setTriggerDescription("GemVault active focus session")
                .setManualInvocationAllowed(true)
                .setEnabled(true)
                .build()

            ruleId = runCatching { nm.addAutomaticZenRule(rule) }.getOrNull()
            if (ruleId.isNullOrBlank()) {
                return DndApplyResult(applied = false)
            }
            prefs.edit().putString(KEY_ZEN_RULE_ID, ruleId).apply()
        }

        val condition = Condition(
            conditionId,
            if (active) "Active Focus Session" else "Focus session ended",
            if (active) Condition.STATE_TRUE else Condition.STATE_FALSE
        )
        val applied = runCatching {
            nm.setAutomaticZenRuleState(ruleId!!, condition)
            true
        }.getOrDefault(false)
        return DndApplyResult(applied = applied)
    }

    @SuppressLint("ApplySharedPref")
    private fun applyLegacyInterruptionFilter(
        context: Context,
        nm: NotificationManager
    ): DndApplyResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasPrior = prefs.getBoolean(KEY_HAS_PRIOR_FILTER, false)
        val priorFilter = nm.currentInterruptionFilter
        return runCatching {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            if (!hasPrior) {
                prefs.edit()
                    .putInt(KEY_PRIOR_FILTER, priorFilter)
                    .putBoolean(KEY_HAS_PRIOR_FILTER, true)
                    .commit()
            }
            DndApplyResult(applied = true)
        }.getOrElse {
            DndApplyResult(applied = false)
        }
    }

    private fun restoreLegacyInterruptionFilter(
        context: Context,
        nm: NotificationManager
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_PRIOR_FILTER, false)) return
        val prior = prefs.getInt(KEY_PRIOR_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL)
        prefs.edit().remove(KEY_HAS_PRIOR_FILTER).apply()
        runCatching { nm.setInterruptionFilter(prior) }
    }
}
