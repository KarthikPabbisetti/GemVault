package com.example.gemvault.data.local.model

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Per-package extended configuration for Daily App Limits, stored in DataStore without altering
 * Room schema v1 compatibility.
 */
data class AppLimitPolicy(
    val packageName: String,
    val maxEmergencyUses: Int = 0,
    val emergencyUsesUsedToday: Int = 0,
    val showRemindersBeforeLimit: Boolean = true,
    val strictMode: Boolean = false,
    val lastResetDayKey: String = ""
) {
    fun normalized(): AppLimitPolicy = copy(
        maxEmergencyUses = maxEmergencyUses.coerceIn(0, MAX_EMERGENCY_USES),
        emergencyUsesUsedToday = emergencyUsesUsedToday.coerceIn(0, MAX_EMERGENCY_USES)
    )

    /**
     * Resets daily emergency counters strictly when [todayDayKey] differs from [lastResetDayKey].
     */
    fun reconcileForDay(todayDayKey: String): AppLimitPolicy {
        val safe = normalized()
        return if (safe.lastResetDayKey.isBlank() || todayDayKey > safe.lastResetDayKey) {
            safe.copy(
                emergencyUsesUsedToday = 0,
                lastResetDayKey = todayDayKey
            )
        } else {
            safe
        }
    }

    fun emergencyUsesRemaining(todayDayKey: String): Int {
        val reconciled = reconcileForDay(todayDayKey)
        if (reconciled.strictMode) return 0
        return (reconciled.maxEmergencyUses - reconciled.emergencyUsesUsedToday).coerceAtLeast(0)
    }

    fun canUseEmergencyPass(todayDayKey: String): Boolean =
        emergencyUsesRemaining(todayDayKey) > 0

    companion object {
        const val MAX_EMERGENCY_USES = 5
        const val EMERGENCY_PASS_MINUTES = 5

        fun decodeMap(rawEncoded: String?): Map<String, AppLimitPolicy> {
            val trimmed = rawEncoded?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "{}") return emptyMap()
            return runCatching {
                val result = linkedMapOf<String, AppLimitPolicy>()
                trimmed.split('\n').forEach { line ->
                    if (line.isBlank()) return@forEach
                    val parts = line.split('|')
                    if (parts.size < 6) return@forEach
                    val pkg = URLDecoder.decode(parts[0], StandardCharsets.UTF_8.name())
                    if (pkg.isBlank()) return@forEach
                    val maxEmergency = parts[1].toIntOrNull() ?: 0
                    val usedToday = parts[2].toIntOrNull() ?: 0
                    val showReminders = parts[3].toBooleanStrictOrNull() ?: true
                    val strictMode = parts[4].toBooleanStrictOrNull() ?: false
                    val dayKey = URLDecoder.decode(parts[5], StandardCharsets.UTF_8.name())
                    result[pkg] = AppLimitPolicy(
                        packageName = pkg,
                        maxEmergencyUses = maxEmergency,
                        emergencyUsesUsedToday = usedToday,
                        showRemindersBeforeLimit = showReminders,
                        strictMode = strictMode,
                        lastResetDayKey = dayKey
                    ).normalized()
                }
                result
            }.getOrDefault(emptyMap())
        }

        fun encodeMap(policies: Map<String, AppLimitPolicy>): String {
            return policies.values
                .map { it.normalized() }
                .filter { it.packageName.isNotBlank() }
                .sortedBy { it.packageName }
                .joinToString(separator = "\n") { p ->
                    val encodedPkg = URLEncoder.encode(p.packageName, StandardCharsets.UTF_8.name())
                    val encodedDay = URLEncoder.encode(p.lastResetDayKey, StandardCharsets.UTF_8.name())
                    "$encodedPkg|${p.maxEmergencyUses}|${p.emergencyUsesUsedToday}|${p.showRemindersBeforeLimit}|${p.strictMode}|$encodedDay"
                }
        }
    }
}
