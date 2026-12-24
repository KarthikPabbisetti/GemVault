package com.example.gemvault.overlay

/**
 * Pure state machine guarding the "Stay in Focus" app-block exit transition so trailing
 * accessibility events from the exiting blocked app cannot flash the overlay on top of Home.
 *
 * Strictly scoped to the app-block "Stay in Focus" overlay: NEVER applied to anti-tamper /
 * uninstall checks or YouTube Shorts/Reels scanning rules.
 */
class StayInFocusExitGuard(
    private val graceWindowMs: Long = DEFAULT_GRACE_WINDOW_MS
) {
    @Volatile
    var exitingBlockedPackage: String? = null
        private set

    @Volatile
    var exitStartedElapsedMs: Long = 0L
        private set

    @Volatile
    var sawHomeSinceExit: Boolean = false
        private set

    @Synchronized
    fun beginExit(blockedPackage: String, nowElapsedMs: Long) {
        if (blockedPackage.isBlank()) {
            clear()
            return
        }
        exitingBlockedPackage = blockedPackage
        exitStartedElapsedMs = nowElapsedMs
        sawHomeSinceExit = false
    }

    @Synchronized
    fun onHomeEvent(nowElapsedMs: Long) {
        if (exitingBlockedPackage == null) return
        if (isExpired(nowElapsedMs)) {
            clear()
            return
        }
        sawHomeSinceExit = true
    }

    @Synchronized
    fun shouldSuppressEvent(
        eventPackage: String,
        isWindowStateChanged: Boolean,
        isWindowContentChanged: Boolean,
        nowElapsedMs: Long
    ): Boolean {
        val exiting = exitingBlockedPackage ?: return false
        if (isExpired(nowElapsedMs)) {
            clear()
            return false
        }
        if (eventPackage != exiting) {
            return false
        }
        if (isWindowContentChanged && !isWindowStateChanged) {
            return true
        }
        if (isWindowStateChanged) {
            if (!sawHomeSinceExit) {
                return true
            }
            // Genuine re-open after Home appeared: clear guard and allow normal blocking.
            clear()
            return false
        }
        return !sawHomeSinceExit
    }

    @Synchronized
    fun shouldSuppressShow(
        targetPackage: String,
        nowElapsedMs: Long
    ): Boolean {
        val exiting = exitingBlockedPackage ?: return false
        if (isExpired(nowElapsedMs)) {
            clear()
            return false
        }
        return targetPackage == exiting && !sawHomeSinceExit
    }

    @Synchronized
    fun clear() {
        exitingBlockedPackage = null
        exitStartedElapsedMs = 0L
        sawHomeSinceExit = false
    }

    private fun isExpired(nowElapsedMs: Long): Boolean {
        val elapsed = nowElapsedMs - exitStartedElapsedMs
        return elapsed < 0L || elapsed >= graceWindowMs
    }

    companion object {
        const val DEFAULT_GRACE_WINDOW_MS = 800L
    }
}
