package com.example.gemvault.data.local.model

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Extended per-schedule preferences stored in DataStore without altering Room schema v1.
 */
data class ScheduleExtraPolicy(
    val scheduleId: Long,
    val alarmToneLabel: String = DEFAULT_ALARM_TONE,
    val breakMinutes: Int = DEFAULT_BREAK_MINUTES,
    val breakCount: Int = DEFAULT_BREAK_COUNT,
    val blockNotifications: Boolean = false,
    val blockHomeScreen: Boolean = false
) {
    fun normalized(): ScheduleExtraPolicy = copy(
        alarmToneLabel = alarmToneLabel.trim().ifBlank { DEFAULT_ALARM_TONE },
        breakMinutes = breakMinutes.coerceIn(1, 30),
        breakCount = breakCount.coerceIn(0, 12),
        blockHomeScreen = false
    )

    companion object {
        const val DEFAULT_ALARM_TONE = "Morning Chime"
        const val DEFAULT_BREAK_MINUTES = 5
        const val DEFAULT_BREAK_COUNT = 4

        fun decodeMap(rawEncoded: String?): Map<Long, ScheduleExtraPolicy> {
            val trimmed = rawEncoded?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "{}") return emptyMap()
            return runCatching {
                val result = linkedMapOf<Long, ScheduleExtraPolicy>()
                trimmed.split('\n').forEach { line ->
                    if (line.isBlank()) return@forEach
                    val parts = line.split('|')
                    if (parts.size < 6) return@forEach
                    val id = parts[0].toLongOrNull() ?: return@forEach
                    if (id <= 0L) return@forEach
                    val tone = URLDecoder.decode(parts[1], StandardCharsets.UTF_8.name())
                    val breakMins = parts[2].toIntOrNull() ?: DEFAULT_BREAK_MINUTES
                    val breakCnt = parts[3].toIntOrNull() ?: DEFAULT_BREAK_COUNT
                    val blockNotifs = parts[4].toBooleanStrictOrNull() ?: false
                    val blockHome = parts[5].toBooleanStrictOrNull() ?: false
                    result[id] = ScheduleExtraPolicy(
                        scheduleId = id,
                        alarmToneLabel = tone,
                        breakMinutes = breakMins,
                        breakCount = breakCnt,
                        blockNotifications = blockNotifs,
                        blockHomeScreen = blockHome
                    ).normalized()
                }
                result
            }.getOrDefault(emptyMap())
        }

        fun encodeMap(policies: Map<Long, ScheduleExtraPolicy>): String {
            return policies.values
                .filter { it.scheduleId > 0L }
                .map { it.normalized() }
                .sortedBy { it.scheduleId }
                .joinToString(separator = "\n") { p ->
                    val encodedTone = URLEncoder.encode(p.alarmToneLabel, StandardCharsets.UTF_8.name())
                    "${p.scheduleId}|$encodedTone|${p.breakMinutes}|${p.breakCount}|${p.blockNotifications}|${p.blockHomeScreen}"
                }
        }
    }
}
