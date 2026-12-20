package com.example.gemvault

import com.example.gemvault.DetoxTimerManager.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetoxTimerManagerTest {

    private class InMemoryStorage : DetoxTimerManager.TimerStorage {
        private val longs = mutableMapOf<String, Long>()
        private val ints = mutableMapOf<String, Int>()
        private val booleans = mutableMapOf<String, Boolean>()

        override fun getLong(key: String, defaultValue: Long): Long = longs[key] ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = booleans[key] ?: defaultValue

        fun setBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }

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
            longs[endElapsedKey] = endElapsed
            longs[durationKey] = durationMillis
            longs[lastKnownElapsedKey] = lastKnownElapsed
            if (bootCount >= 0) {
                ints[bootCountKey] = bootCount
            } else {
                ints.remove(bootCountKey)
            }
        }

        override fun updateCheckpoint(
            lastKnownElapsedKey: String,
            lastKnownElapsed: Long,
            bootCountKey: String,
            bootCount: Int
        ) {
            longs[lastKnownElapsedKey] = lastKnownElapsed
            if (bootCount >= 0) {
                ints[bootCountKey] = bootCount
            }
        }

        override fun clearTimer(
            endElapsedKey: String,
            durationKey: String,
            lastKnownElapsedKey: String,
            bootCountKey: String
        ) {
            longs[endElapsedKey] = 0L
            longs[durationKey] = 0L
            longs[lastKnownElapsedKey] = 0L
            ints.remove(bootCountKey)
        }
    }

    @Test
    fun startTimer_rejectsZeroOrNegativeDuration() {
        val storage = InMemoryStorage()
        assertFalse(DetoxTimerManager.startTimer(storage, Platform.YOUTUBE, 0L, 1_000L, 1))
        assertFalse(DetoxTimerManager.startTimer(storage, Platform.YOUTUBE, -5_000L, 1_000L, 1))
        assertEquals(0L, storage.getLong(Platform.YOUTUBE.endElapsedKey, 0L))
    }

    @Test
    fun reconcileTimer_tracksActiveAndClearsWhenExpired() {
        val storage = InMemoryStorage()
        assertTrue(DetoxTimerManager.startTimer(storage, Platform.YOUTUBE, 60_000L, 10_000L, 2))

        val active = DetoxTimerManager.reconcileTimer(storage, Platform.YOUTUBE, 40_000L, 2)
        assertTrue(active.isActive)
        assertEquals(30_000L, active.remainingMillis)
        assertFalse(active.justExpired)

        val expired = DetoxTimerManager.reconcileTimer(storage, Platform.YOUTUBE, 70_000L, 2)
        assertFalse(expired.isActive)
        assertEquals(0L, expired.remainingMillis)
        assertTrue(expired.justExpired)
        assertEquals(0L, storage.getLong(Platform.YOUTUBE.endElapsedKey, -1L))
    }

    @Test
    fun reconcileTimer_preservesRemainingTimeAcrossBootCountChange() {
        val storage = InMemoryStorage()
        assertTrue(DetoxTimerManager.startTimer(storage, Platform.INSTAGRAM, 120_000L, 50_000L, 5))

        // Checkpoint updates at 80_000ms (90_000ms remaining)
        val mid = DetoxTimerManager.reconcileTimer(storage, Platform.INSTAGRAM, 80_000L, 5)
        assertTrue(mid.isActive)
        assertEquals(90_000L, mid.remainingMillis)

        // Device reboots: bootCount increments to 6, elapsedRealtime is larger than previous checkpoint!
        val afterReboot = DetoxTimerManager.reconcileTimer(storage, Platform.INSTAGRAM, 100_000L, 6)
        assertTrue(afterReboot.isActive)
        assertEquals(90_000L, afterReboot.remainingMillis)
        assertEquals(190_000L, storage.getLong(Platform.INSTAGRAM.endElapsedKey, 0L))
        assertEquals(6, storage.getInt(Platform.INSTAGRAM.bootCountKey, -1))
    }

    @Test
    fun reconcileTimer_preservesRemainingTimeWhenElapsedDropsWithoutBootCount() {
        val storage = InMemoryStorage()
        assertTrue(DetoxTimerManager.startTimer(storage, Platform.YOUTUBE, 100_000L, 500_000L, -1))

        val checkpointed = DetoxTimerManager.reconcileTimer(storage, Platform.YOUTUBE, 520_000L, -1)
        assertTrue(checkpointed.isActive)
        assertEquals(80_000L, checkpointed.remainingMillis)

        // Reboot detected via elapsedRealtime drop when BOOT_COUNT is unavailable
        val afterReboot = DetoxTimerManager.reconcileTimer(storage, Platform.YOUTUBE, 3_000L, -1)
        assertTrue(afterReboot.isActive)
        assertEquals(80_000L, afterReboot.remainingMillis)
        assertEquals(83_000L, storage.getLong(Platform.YOUTUBE.endElapsedKey, 0L))
    }

    @Test
    fun toDisplayHms_usesCeilingSeconds() {
        assertEquals(Triple(0, 1, 0), DetoxTimerManager.toDisplayHms(60_000L))
        assertEquals(Triple(0, 1, 0), DetoxTimerManager.toDisplayHms(59_001L))
        assertEquals(Triple(0, 0, 59), DetoxTimerManager.toDisplayHms(59_000L))
        assertEquals(Triple(0, 0, 1), DetoxTimerManager.toDisplayHms(1L))
        assertEquals(Triple(0, 0, 0), DetoxTimerManager.toDisplayHms(0L))
    }

    @Test
    fun strictModeQuery_readsPlatformFlag() {
        val storage = InMemoryStorage()
        assertFalse(DetoxTimerManager.isStrictModeEnabled(storage, Platform.YOUTUBE))
        storage.setBoolean(DetoxTimerManager.PREF_YT_STRICT_MODE, true)
        assertTrue(DetoxTimerManager.isStrictModeEnabled(storage, Platform.YOUTUBE))
        assertFalse(DetoxTimerManager.isStrictModeEnabled(storage, Platform.INSTAGRAM))
    }
}
