package com.example.gemvault

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockMath
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.scheduler.OemBatteryGuide
import com.example.gemvault.scheduler.ScheduleTriggerCalculator
import com.example.gemvault.ui.common.ScheduleDayBits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Part5HardeningTest {

    @Test
    fun directBootLockMath_preventsRebootBypass_andAvoids162HourFalseLockout() {
        val thirtyMinMs = 30 * 60_000L
        val snapshot = DirectBootLockSnapshot(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "1",
            startWallMs = 1_700_000_000_000L,
            startElapsedRealtimeMs = 100_000L,
            lastKnownElapsedRealtimeMs = 400_000L, // 5m elapsed pre-reboot
            lastKnownWallMs = 1_700_000_300_000L,
            durationMs = thirtyMinMs,
            bootCountAtStart = 7,
            accumulatedPreRebootMs = 0L,
            hideHomeScreen = true,
            uninstallProtected = true
        )

        // 1) Normal reboot lasting 2 minutes: elapsed resets to 5_000ms, bootCount increments to 8
        val rebooted = DirectBootLockMath.reconcile(
            lock = snapshot,
            currentElapsedMs = 5_000L,
            nowWallMs = snapshot.lastKnownWallMs + 120_000L,
            currentBootCount = 8
        )
        assertTrue(rebooted.isActive)
        // Consumed = 5m + 2m = 7m -> 23m remaining (no reboot bypass)
        assertEquals(23 * 60_000L, rebooted.remainingMs)
        assertEquals(5_000L, rebooted.updated!!.startElapsedRealtimeMs)
        assertEquals(8, rebooted.updated!!.bootCountAtStart)

        // 2) Abnormal +162h wall clock jump across reboot must remain strictly bounded <= durationMs
        val bigWallJump = DirectBootLockMath.reconcile(
            lock = snapshot.copy(durationMs = 8 * 3_600_000L),
            currentElapsedMs = 5_000L,
            nowWallMs = snapshot.lastKnownWallMs + 162L * 3_600_000L,
            currentBootCount = 8
        )
        assertTrue(bigWallJump.isActive)
        assertTrue(bigWallJump.remainingMs in 1L..(8 * 3_600_000L))

        // 3) Rebooting after duration expires clears the lock cleanly
        val expiredAcrossReboot = DirectBootLockMath.reconcile(
            lock = snapshot,
            currentElapsedMs = 5_000L,
            nowWallMs = snapshot.lastKnownWallMs + 45 * 60_000L,
            currentBootCount = 8
        )
        assertFalse(expiredAcrossReboot.isActive)
        assertNull(expiredAcrossReboot.updated)
        assertEquals(0L, expiredAcrossReboot.remainingMs)
    }

    @Test
    fun scheduleTriggerCalculator_handlesWeekdaysMidnightWrapAndSnooze() {
        val zone = ZoneId.of("UTC")
        // Friday 2026-12-11 10:00 AM
        val fridayMorning = LocalDateTime.of(2026, 12, 11, 10, 0)
        // Schedule is Mon-Fri 08:00-09:00 (already ended Friday -> next trigger Monday 2026-12-14 08:00)
        val weekdayRoutine = ScheduleEntity(
            id = 10L,
            title = "Morning Physics",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = ScheduleDayBits.WEEKDAYS,
            startMinuteOfDay = 8 * 60,
            endMinuteOfDay = 9 * 60,
            isEnabled = true
        )
        val nextMonday = ScheduleTriggerCalculator.computeUpcomingWindow(weekdayRoutine, fridayMorning, zone)
        assertNotNull(nextMonday)
        val expectedMondayStart = LocalDateTime.of(2026, 12, 14, 8, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedMondayStart, nextMonday!!.startEpochMs)

        // Night Detox wrapping midnight: 23:00 -> 07:00 checked at 01:30 AM Saturday should still finish Saturday 07:00
        val saturdayNightCheck = LocalDateTime.of(2026, 12, 12, 1, 30)
        val nightRoutine = ScheduleEntity(
            id = 11L,
            title = "Night Detox",
            emoji = "🌙",
            type = ScheduleType.NIGHT_MODE,
            daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
            startMinuteOfDay = 23 * 60,
            endMinuteOfDay = 7 * 60,
            isEnabled = true
        )
        val activeNightWindow = ScheduleTriggerCalculator.computeUpcomingWindow(nightRoutine, saturdayNightCheck, zone)
        assertNotNull(activeNightWindow)
        val expectedSatEnd = LocalDateTime.of(2026, 12, 12, 7, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedSatEnd, activeNightWindow!!.endEpochMs)

        // Disabled schedule yields null
        assertNull(ScheduleTriggerCalculator.computeUpcomingWindow(nightRoutine.copy(isEnabled = false), fridayMorning, zone))
    }

    @Test
    fun oemBatteryGuide_returnsTailoredVendorSteps() {
        val moto = OemBatteryGuide.forManufacturer("motorola")
        assertTrue(moto.vendorTitle.contains("Motorola"))
        assertTrue(moto.steps.any { it.contains("Unrestricted") })
        assertTrue(moto.steps.any { it.contains("Adaptive Battery") })

        val xiaomi = OemBatteryGuide.forManufacturer("POCO")
        assertTrue(xiaomi.vendorTitle.contains("Xiaomi"))
        assertTrue(xiaomi.steps.any { it.contains("Autostart") })

        val samsung = OemBatteryGuide.forManufacturer("Samsung")
        assertTrue(samsung.vendorTitle.contains("Samsung"))
        assertTrue(samsung.steps.any { it.contains("Never auto sleeping") })

        val oneplus = OemBatteryGuide.forManufacturer("OnePlus")
        assertTrue(oneplus.steps.any { it.contains("Allow background activity") })
    }

    @Test
    fun directBootLockStore_persistsAndReconcilesInDeviceProtectedStorage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        val nowWallMs = System.currentTimeMillis()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val currentBootCount = DetoxTimerManager.getCurrentBootCount(context)
        val entity = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "42",
            startWallMs = nowWallMs,
            startElapsedRealtimeMs = nowElapsedMs,
            durationMs = 20 * 60_000L,
            bootCountAtStart = currentBootCount,
            hideHomeScreen = true,
            blockSplitScreen = true,
            blockFloatingWindow = true,
            uninstallProtected = true
        )

        DirectBootLockStore.upsertLock(context, entity, nowElapsedMs = nowElapsedMs, nowWallMs = nowWallMs)
        assertTrue(DirectBootLockStore.hasActiveStrictLock(context))
        assertTrue(DirectBootLockStore.isHideHomeScreenActiveInDirectBoot(context))
        assertTrue(DirectBootLockStore.isUninstallProtectedInDirectBoot(context))

        val reconciled = DirectBootLockStore.reconcileAll(
            context = context,
            currentElapsedMs = 1_000L,
            nowWallMs = nowWallMs + 60_000L,
            currentBootCount = currentBootCount + 1
        )
        assertEquals(1, reconciled.size)
        assertTrue(reconciled[0].accumulatedPreRebootMs in 55_000L..65_000L)

        DirectBootLockStore.removeLock(context, "active_focus_session")
        assertFalse(DirectBootLockStore.hasActiveStrictLock(context))
    }
}
