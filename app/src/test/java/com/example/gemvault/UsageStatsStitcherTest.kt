package com.example.gemvault

import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.UsageEventRecord
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_ACTIVITY_PAUSED
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_ACTIVITY_RESUMED
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_ACTIVITY_STOPPED
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_DEVICE_SHUTDOWN
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_KEYGUARD_SHOWN
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class UsageStatsStitcherTest {

    private val zone = ZoneId.of("UTC")
    private val day1 = LocalDate.of(2026, 12, 6)
    private val day2 = LocalDate.of(2026, 12, 7)

    private fun epoch(date: LocalDate, hour: Int, minute: Int, second: Int = 0): Long =
        date.atTime(hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun normalForegroundSession_stitchesExactDurationAndLaunches() {
        val dayStart = epoch(day2, 0, 0)
        val nowMs = epoch(day2, 10, 30)

        val events = listOf(
            UsageEventRecord("com.google.android.youtube", "MainActivity", EVENT_ACTIVITY_RESUMED, epoch(day2, 9, 0)),
            UsageEventRecord("com.google.android.youtube", "MainActivity", EVENT_ACTIVITY_PAUSED, epoch(day2, 9, 25)),
            UsageEventRecord("com.google.android.youtube", "WatchActivity", EVENT_ACTIVITY_RESUMED, epoch(day2, 10, 0)),
            UsageEventRecord("com.google.android.youtube", "WatchActivity", EVENT_ACTIVITY_STOPPED, epoch(day2, 10, 15)),
            // Still open while screen is interactive -> counts 10m up to nowMs
            UsageEventRecord("com.ichi2.anki", "DeckPicker", EVENT_ACTIVITY_RESUMED, epoch(day2, 10, 20))
        )

        val result = UsageStatsStitcher.stitchEvents(
            events = events,
            startOfLocalDayMs = dayStart,
            endOfWindowMs = nowMs,
            isScreenInteractiveAtEnd = true
        )

        val yt = result["com.google.android.youtube"]!!
        assertEquals((25 + 15) * 60_000L, yt.foregroundMs)
        assertEquals(2, yt.launchCount)

        val anki = result["com.ichi2.anki"]!!
        assertEquals(10 * 60_000L, anki.foregroundMs)
        assertEquals(1, anki.launchCount)
    }

    @Test
    fun overnightScreenNonInteractive_closesAllOpenActivitiesZeroPhantomTime() {
        val day1Start = epoch(day1, 0, 0)
        val day1End = epoch(day2, 0, 0)
        val day2End = epoch(day2, 8, 0)

        // User opens Instagram at 23:30, turns off screen at 23:35, never pauses explicitly
        val day1Events = listOf(
            UsageEventRecord("com.instagram.android", "MainActivity", EVENT_ACTIVITY_RESUMED, epoch(day1, 23, 30)),
            UsageEventRecord("android", null, EVENT_SCREEN_NON_INTERACTIVE, epoch(day1, 23, 35))
        )

        val day1Stitched = UsageStatsStitcher.stitchEvents(
            events = day1Events,
            startOfLocalDayMs = day1Start,
            endOfWindowMs = day1End,
            isScreenInteractiveAtEnd = false
        )
        assertEquals(5 * 60_000L, day1Stitched["com.instagram.android"]?.foregroundMs)

        // Day 2 morning check (even if screen is now interactive at 08:00): zero overnight phantom time!
        val day2Events = listOf(
            UsageEventRecord("com.instagram.android", "MainActivity", EVENT_ACTIVITY_RESUMED, epoch(day1, 23, 59, 10)),
            UsageEventRecord("android", null, EVENT_SCREEN_NON_INTERACTIVE, epoch(day1, 23, 59, 30))
        )
        val day2Stitched = UsageStatsStitcher.stitchEvents(
            events = day2Events,
            startOfLocalDayMs = day1End,
            endOfWindowMs = day2End,
            isScreenInteractiveAtEnd = true
        )
        assertNull(day2Stitched["com.instagram.android"])

        // KEYGUARD_SHOWN and DEVICE_SHUTDOWN also close all open activities
        val lockEvents = listOf(
            UsageEventRecord("com.reddit.frontpage", "Main", EVENT_ACTIVITY_RESUMED, epoch(day2, 1, 0)),
            UsageEventRecord("android", null, EVENT_KEYGUARD_SHOWN, epoch(day2, 1, 4)),
            UsageEventRecord("com.chess", "Play", EVENT_ACTIVITY_RESUMED, epoch(day2, 2, 0)),
            UsageEventRecord("android", null, EVENT_DEVICE_SHUTDOWN, epoch(day2, 2, 6))
        )
        val lockResult = UsageStatsStitcher.stitchEvents(
            events = lockEvents,
            startOfLocalDayMs = day1End,
            endOfWindowMs = day2End,
            isScreenInteractiveAtEnd = false
        )
        assertEquals(4 * 60_000L, lockResult["com.reddit.frontpage"]?.foregroundMs)
        assertEquals(6 * 60_000L, lockResult["com.chess"]?.foregroundMs)
    }

    @Test
    fun crossMidnightSession_1155PmTo1210Am_clampsCleanlyAcrossDays() {
        val day1Start = epoch(day1, 0, 0)
        val midnight = epoch(day2, 0, 0)
        val day2End = epoch(day2, 9, 0)

        val events = listOf(
            UsageEventRecord("com.google.android.youtube", "Watch", EVENT_ACTIVITY_RESUMED, epoch(day1, 23, 55)),
            UsageEventRecord("com.google.android.youtube", "Watch", EVENT_ACTIVITY_PAUSED, epoch(day2, 0, 10))
        )

        // Day 1 gets 11:55 PM -> 12:00 AM = 5 minutes
        val day1Result = UsageStatsStitcher.stitchEvents(
            events = events,
            startOfLocalDayMs = day1Start,
            endOfWindowMs = midnight,
            isScreenInteractiveAtEnd = false
        )
        assertEquals(5 * 60_000L, day1Result["com.google.android.youtube"]?.foregroundMs)

        // Day 2 gets 12:00 AM -> 12:10 AM = 10 minutes
        val day2Result = UsageStatsStitcher.stitchEvents(
            events = events,
            startOfLocalDayMs = midnight,
            endOfWindowMs = day2End,
            isScreenInteractiveAtEnd = false
        )
        assertEquals(10 * 60_000L, day2Result["com.google.android.youtube"]?.foregroundMs)
    }

    @Test
    fun negativeAndOutOfOrderTimestamps_areSafelyIgnoredWithoutPhantomOrNegativeTime() {
        val dayStart = epoch(day2, 0, 0)
        val nowMs = epoch(day2, 12, 0)

        val events = listOf(
            // Negative timestamp ignored
            UsageEventRecord("com.instagram.android", "Main", EVENT_ACTIVITY_RESUMED, -5_000L),
            // Resumed at 10:10, then stale out-of-order PAUSED at 10:00 -> discarded safely (0ms)
            UsageEventRecord("com.reddit.frontpage", "Main", EVENT_ACTIVITY_RESUMED, epoch(day2, 10, 10)),
            UsageEventRecord("com.reddit.frontpage", "Main", EVENT_ACTIVITY_PAUSED, epoch(day2, 10, 0)),
            // Valid 3-minute session afterwards
            UsageEventRecord("com.ichi2.anki", "Main", EVENT_ACTIVITY_RESUMED, epoch(day2, 11, 0)),
            // Stale earlier resume for same component ignored
            UsageEventRecord("com.ichi2.anki", "Main", EVENT_ACTIVITY_RESUMED, epoch(day2, 10, 50)),
            UsageEventRecord("com.ichi2.anki", "Main", EVENT_ACTIVITY_PAUSED, epoch(day2, 11, 3))
        )

        val result = UsageStatsStitcher.stitchEvents(
            events = events,
            startOfLocalDayMs = dayStart,
            endOfWindowMs = nowMs,
            isScreenInteractiveAtEnd = false
        )

        assertNull(result["com.instagram.android"])
        assertNull(result["com.reddit.frontpage"])
        assertEquals(3 * 60_000L, result["com.ichi2.anki"]?.foregroundMs)
    }

    @Test
    fun appCategoryClassifier_providesDistractingProductiveAndAlwaysAllowedDefaults() {
        val defaults = AppCategoryClassifier.defaultEntities(1000L).associateBy { it.packageName }

        assertEquals(AppBucket.DISTRACTING, defaults["com.google.android.youtube"]?.bucket)
        assertEquals(AppBucket.DISTRACTING, defaults["com.instagram.android"]?.bucket)
        assertEquals(AppBucket.DISTRACTING, defaults["org.lichess.mobileapp"]?.bucket)
        assertEquals(AppBucket.DISTRACTING, defaults["com.chess"]?.bucket)

        assertEquals(AppBucket.PRODUCTIVE, defaults["com.example.gemvault"]?.bucket)
        assertEquals(AppBucket.PRODUCTIVE, defaults["com.ichi2.anki"]?.bucket)
        assertEquals(AppBucket.PRODUCTIVE, defaults["notion.id"]?.bucket)

        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.google.android.dialer", defaults["com.google.android.dialer"]))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.google.android.apps.nbu.paisa.user", defaults["com.google.android.apps.nbu.paisa.user"]))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.phonepe.app", defaults["com.phonepe.app"]))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.sbi.lotusintouch", defaults["com.sbi.lotusintouch"]))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("net.one97.paytm", defaults["net.one97.paytm"]))
        assertFalse(AppCategoryClassifier.isAlwaysAllowed("com.instagram.android", defaults["com.instagram.android"]))
    }
}
