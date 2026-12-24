package com.example.gemvault

import com.example.gemvault.overlay.StayInFocusExitGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StayInFocusExitGuardTest {

    private val telegram = "org.telegram.messenger"
    private val instagram = "com.instagram.android"

    @Test
    fun suppressesTrailingContentAndPreHomeStateEventsWithinGraceWindow() {
        val guard = StayInFocusExitGuard()
        guard.beginExit(telegram, nowElapsedMs = 1_000L)

        assertEquals(telegram, guard.exitingBlockedPackage)
        assertFalse(guard.sawHomeSinceExit)

        // Trailing TYPE_WINDOW_CONTENT_CHANGED before Home
        assertTrue(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                nowElapsedMs = 1_120L
            )
        )
        // Trailing TYPE_WINDOW_STATE_CHANGED before Home
        assertTrue(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = true,
                isWindowContentChanged = false,
                nowElapsedMs = 1_250L
            )
        )
        // Direct show attempt suppressed before Home lands
        assertTrue(guard.shouldSuppressShow(telegram, nowElapsedMs = 1_260L))

        // Home lands -> mark sawHomeSinceExit, still suppress trailing content events
        guard.onHomeEvent(nowElapsedMs = 1_300L)
        assertTrue(guard.sawHomeSinceExit)
        assertTrue(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                nowElapsedMs = 1_450L
            )
        )
    }

    @Test
    fun allowsReblockingSameAppOnFreshWindowStateChangedAfterHome() {
        val guard = StayInFocusExitGuard()
        guard.beginExit(telegram, nowElapsedMs = 1_000L)
        guard.onHomeEvent(nowElapsedMs = 1_200L)
        assertTrue(guard.sawHomeSinceExit)

        // Fresh TYPE_WINDOW_STATE_CHANGED after Home -> genuine re-open
        assertFalse(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = true,
                isWindowContentChanged = false,
                nowElapsedMs = 1_500L
            )
        )
        assertNull(guard.exitingBlockedPackage)
        assertFalse(guard.shouldSuppressShow(telegram, nowElapsedMs = 1_500L))
    }

    @Test
    fun allowsBlockingDifferentAppImmediatelyDuringGraceWindow() {
        val guard = StayInFocusExitGuard()
        guard.beginExit(telegram, nowElapsedMs = 1_000L)

        assertFalse(
            guard.shouldSuppressEvent(
                eventPackage = instagram,
                isWindowStateChanged = true,
                isWindowContentChanged = false,
                nowElapsedMs = 1_100L
            )
        )
        assertFalse(
            guard.shouldSuppressEvent(
                eventPackage = instagram,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                nowElapsedMs = 1_150L
            )
        )
        assertFalse(guard.shouldSuppressShow(instagram, nowElapsedMs = 1_150L))
    }

    @Test
    fun expiresCleanlyAfter800Ms() {
        val guard = StayInFocusExitGuard()
        guard.beginExit(telegram, nowElapsedMs = 1_000L)

        assertTrue(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                nowElapsedMs = 1_799L
            )
        )
        // At exactly 800 ms elapsed, guard expires and clears
        assertFalse(
            guard.shouldSuppressEvent(
                eventPackage = telegram,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                nowElapsedMs = 1_800L
            )
        )
        assertNull(guard.exitingBlockedPackage)
        assertFalse(guard.shouldSuppressShow(telegram, nowElapsedMs = 1_800L))
    }
}
