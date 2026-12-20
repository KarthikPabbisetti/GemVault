package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.core.content.edit

/**
 * Manages detox timer state, boot-safe elapsed time reconciliation, and strict-mode queries
 * shared between [MainActivity] and [ShortsBlockerService].
 */
object DetoxTimerManager {

    const val PREFS_NAME = "GemVaultPrefs"
    const val PREF_YT_STRICT_MODE = "PREF_YT_STRICT_MODE"
    const val PREF_IG_STRICT_MODE = "PREF_IG_STRICT_MODE"
    const val CHECKPOINT_INTERVAL_MS = 5_000L

    enum class Platform(
        val endElapsedKey: String,
        val durationKey: String,
        val lastKnownElapsedKey: String,
        val bootCountKey: String,
        val strictModeKey: String
    ) {
        YOUTUBE(
            endElapsedKey = "yt_timer_end_elapsed",
            durationKey = "yt_timer_duration_ms",
            lastKnownElapsedKey = "yt_last_known_elapsed",
            bootCountKey = "yt_boot_count",
            strictModeKey = PREF_YT_STRICT_MODE
        ),
        INSTAGRAM(
            endElapsedKey = "ig_timer_end_elapsed",
            durationKey = "ig_timer_duration_ms",
            lastKnownElapsedKey = "ig_last_known_elapsed",
            bootCountKey = "ig_boot_count",
            strictModeKey = PREF_IG_STRICT_MODE
        )
    }

    data class TimerState(
        val isActive: Boolean,
        val remainingMillis: Long,
        val justExpired: Boolean
    )

    interface TimerStorage {
        fun getLong(key: String, defaultValue: Long): Long
        fun getInt(key: String, defaultValue: Int): Int
        fun getBoolean(key: String, defaultValue: Boolean): Boolean
        fun putTimerValues(
            endElapsedKey: String,
            endElapsed: Long,
            durationKey: String,
            durationMillis: Long,
            lastKnownElapsedKey: String,
            lastKnownElapsed: Long,
            bootCountKey: String,
            bootCount: Int
        )
        fun updateCheckpoint(
            lastKnownElapsedKey: String,
            lastKnownElapsed: Long,
            bootCountKey: String,
            bootCount: Int
        )
        fun clearTimer(
            endElapsedKey: String,
            durationKey: String,
            lastKnownElapsedKey: String,
            bootCountKey: String
        )
    }

    class SharedPrefsStorage(private val prefs: SharedPreferences) : TimerStorage {
        override fun getLong(key: String, defaultValue: Long): Long =
            prefs.getLong(key, defaultValue)

        override fun getInt(key: String, defaultValue: Int): Int =
            prefs.getInt(key, defaultValue)

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            prefs.getBoolean(key, defaultValue)

        override fun putTimerValues(
            endElapsedKey: String,
            endElapsed: Long,
            durationKey: String,
            durationMillis: Long,
            lastKnownElapsedKey: String,
            lastKnownElapsed: Long,
            bootCountKey: String,
            bootCount: Int
        ) {
            prefs.edit {
                putLong(endElapsedKey, endElapsed)
                putLong(durationKey, durationMillis)
                putLong(lastKnownElapsedKey, lastKnownElapsed)
                if (bootCount >= 0) {
                    putInt(bootCountKey, bootCount)
                } else {
                    remove(bootCountKey)
                }
            }
        }

        override fun updateCheckpoint(
            lastKnownElapsedKey: String,
            lastKnownElapsed: Long,
            bootCountKey: String,
            bootCount: Int
        ) {
            prefs.edit {
                putLong(lastKnownElapsedKey, lastKnownElapsed)
                if (bootCount >= 0) {
                    putInt(bootCountKey, bootCount)
                }
            }
        }

        override fun clearTimer(
            endElapsedKey: String,
            durationKey: String,
            lastKnownElapsedKey: String,
            bootCountKey: String
        ) {
            prefs.edit {
                putLong(endElapsedKey, 0L)
                putLong(durationKey, 0L)
                putLong(lastKnownElapsedKey, 0L)
                remove(bootCountKey)
            }
        }
    }

    fun getCurrentBootCount(context: Context): Int {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: SecurityException) {
            -1
        }
    }

    /**
     * Starts a detox timer for [platform]. Returns `false` if [durationMillis] is not positive.
     */
    fun startTimer(
        storage: TimerStorage,
        platform: Platform,
        durationMillis: Long,
        currentElapsed: Long,
        bootCount: Int
    ): Boolean {
        if (durationMillis <= 0L) return false
        val endElapsed = currentElapsed + durationMillis
        storage.putTimerValues(
            endElapsedKey = platform.endElapsedKey,
            endElapsed = endElapsed,
            durationKey = platform.durationKey,
            durationMillis = durationMillis,
            lastKnownElapsedKey = platform.lastKnownElapsedKey,
            lastKnownElapsed = currentElapsed,
            bootCountKey = platform.bootCountKey,
            bootCount = bootCount
        )
        return true
    }

    fun cancelTimer(storage: TimerStorage, platform: Platform) {
        storage.clearTimer(
            endElapsedKey = platform.endElapsedKey,
            durationKey = platform.durationKey,
            lastKnownElapsedKey = platform.lastKnownElapsedKey,
            bootCountKey = platform.bootCountKey
        )
    }

    /**
     * Reconciles stored timer timestamps with the current monotonic clock and boot count.
     * Across a device reboot, remaining duration as of the last checkpoint is preserved rather
     * than cancelling the timer, preventing strict-mode bypass via restart.
     */
    fun reconcileTimer(
        storage: TimerStorage,
        platform: Platform,
        currentElapsed: Long,
        bootCount: Int,
        persistCheckpoint: Boolean = true
    ): TimerState {
        val endElapsed = storage.getLong(platform.endElapsedKey, 0L)
        if (endElapsed <= 0L) {
            return TimerState(isActive = false, remainingMillis = 0L, justExpired = false)
        }

        val lastKnownElapsed = storage.getLong(platform.lastKnownElapsedKey, 0L)
        val savedBootCount = storage.getInt(platform.bootCountKey, -1)

        val rebootDetected =
            (bootCount >= 0 && savedBootCount >= 0 && bootCount != savedBootCount) ||
                (lastKnownElapsed > 0L && currentElapsed < lastKnownElapsed)

        if (rebootDetected) {
            val durationMillis = storage.getLong(platform.durationKey, 0L)
            val rawRemaining = (endElapsed - lastKnownElapsed).coerceAtLeast(0L)
            val remainingAtLastCheckpoint = if (durationMillis > 0L) {
                rawRemaining.coerceIn(0L, durationMillis)
            } else {
                rawRemaining
            }
            if (remainingAtLastCheckpoint <= 0L) {
                cancelTimer(storage, platform)
                return TimerState(isActive = false, remainingMillis = 0L, justExpired = true)
            }
            val persistedDuration = if (durationMillis > 0L) durationMillis else remainingAtLastCheckpoint
            storage.putTimerValues(
                endElapsedKey = platform.endElapsedKey,
                endElapsed = currentElapsed + remainingAtLastCheckpoint,
                durationKey = platform.durationKey,
                durationMillis = persistedDuration,
                lastKnownElapsedKey = platform.lastKnownElapsedKey,
                lastKnownElapsed = currentElapsed,
                bootCountKey = platform.bootCountKey,
                bootCount = bootCount
            )
            return TimerState(
                isActive = true,
                remainingMillis = remainingAtLastCheckpoint,
                justExpired = false
            )
        }

        val remaining = endElapsed - currentElapsed
        if (remaining <= 0L) {
            cancelTimer(storage, platform)
            return TimerState(isActive = false, remainingMillis = 0L, justExpired = true)
        }

        val shouldPersist = persistCheckpoint && (
            lastKnownElapsed == 0L ||
                currentElapsed - lastKnownElapsed >= CHECKPOINT_INTERVAL_MS ||
                (savedBootCount < 0 && bootCount >= 0)
            )
        if (shouldPersist) {
            storage.updateCheckpoint(
                lastKnownElapsedKey = platform.lastKnownElapsedKey,
                lastKnownElapsed = currentElapsed,
                bootCountKey = platform.bootCountKey,
                bootCount = bootCount
            )
        }

        return TimerState(isActive = true, remainingMillis = remaining, justExpired = false)
    }

    fun isStrictModeEnabled(storage: TimerStorage, platform: Platform): Boolean =
        storage.getBoolean(platform.strictModeKey, false)

    /**
     * Converts remaining milliseconds into `(hours, minutes, seconds)` using ceiling rounding
     * so a fresh 1-minute timer initially renders `00:01:00` and counts down to `00:00:01`.
     */
    fun toDisplayHms(remainingMillis: Long): Triple<Int, Int, Int> {
        if (remainingMillis <= 0L) return Triple(0, 0, 0)
        val totalSeconds = (remainingMillis + 999L) / 1000L
        val hours = (totalSeconds / 3600L).toInt()
        val minutes = ((totalSeconds % 3600L) / 60L).toInt()
        val seconds = (totalSeconds % 60L).toInt()
        return Triple(hours, minutes, seconds)
    }
}
