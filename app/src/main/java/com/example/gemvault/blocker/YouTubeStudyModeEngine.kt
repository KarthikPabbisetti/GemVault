package com.example.gemvault.blocker

import android.view.accessibility.AccessibilityNodeInfo
import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.ShortsDetectionRules
import java.text.Normalizer
import java.util.Locale

data class YouTubeScreenAnalysis(
    val isWatchPage: Boolean,
    val isHomeTabSelected: Boolean,
    val isSearchActive: Boolean,
    val detectedChannelName: String?
)

sealed interface YouTubeStudyDecision {
    data object Allowed : YouTubeStudyDecision
    data object BlockedHomeFeed : YouTubeStudyDecision
    data class BlockedNonStudyChannel(val channelName: String) : YouTubeStudyDecision
}

enum class StudyModeExitAction {
    BACK_AND_PAUSE,
    FALLBACK_HOME
}

/**
 * Tracks repeated in-app Back attempts for the same blocked YouTube Study Mode surface so normal
 * autoplay/channel/Short blocks step back inside YouTube without ejecting the user, and only
 * fall back to `GLOBAL_ACTION_HOME` if the user remains stuck on the same blocked surface.
 */
class StudyModeSoftBackTracker(
    private val maxBackAttemptsBeforeHome: Int = DEFAULT_MAX_BACK_ATTEMPTS,
    private val resetWindowMs: Long = DEFAULT_RESET_WINDOW_MS
) {
    private var lastSurfaceKey: String? = null
    private var consecutiveBackCount: Int = 0
    private var lastAttemptElapsedMs: Long = -1L
    private var graceSurfaceKey: String? = null
    private var graceUntilElapsedMs: Long = -1L

    @Synchronized
    fun nextAction(surfaceKey: String, nowElapsedMs: Long): StudyModeExitAction {
        val expired = lastAttemptElapsedMs >= 0L &&
            (nowElapsedMs - lastAttemptElapsedMs) > resetWindowMs
        if (expired || lastSurfaceKey != surfaceKey) {
            lastSurfaceKey = surfaceKey
            consecutiveBackCount = 0
        }
        lastAttemptElapsedMs = nowElapsedMs
        consecutiveBackCount += 1
        return if (consecutiveBackCount > maxBackAttemptsBeforeHome) {
            reset()
            StudyModeExitAction.FALLBACK_HOME
        } else {
            StudyModeExitAction.BACK_AND_PAUSE
        }
    }

    @Synchronized
    fun recordGraceWindow(
        surfaceKey: String,
        nowElapsedMs: Long,
        graceMs: Long = DEFAULT_BACK_GRACE_MS
    ) {
        graceSurfaceKey = surfaceKey
        graceUntilElapsedMs = nowElapsedMs + graceMs.coerceAtLeast(0L)
    }

    @Synchronized
    fun remainingGraceMs(surfaceKey: String, nowElapsedMs: Long): Long {
        if (graceSurfaceKey != surfaceKey || graceUntilElapsedMs < 0L) return 0L
        val remaining = graceUntilElapsedMs - nowElapsedMs
        return if (remaining > 0L) remaining else 0L
    }

    @Synchronized
    fun isInGraceWindow(surfaceKey: String, nowElapsedMs: Long): Boolean =
        remainingGraceMs(surfaceKey, nowElapsedMs) > 0L

    @Synchronized
    fun reset() {
        lastSurfaceKey = null
        consecutiveBackCount = 0
        lastAttemptElapsedMs = -1L
        graceSurfaceKey = null
        graceUntilElapsedMs = -1L
    }

    companion object {
        const val DEFAULT_MAX_BACK_ATTEMPTS = 2
        const val DEFAULT_RESET_WINDOW_MS = 10_000L
        const val DEFAULT_BACK_GRACE_MS = 600L
    }
}

/**
 * Evaluates YouTube screens for Study Mode: normalizes whitelisted channel names/handles,
 * extracts watch-page channel attribution from Accessibility nodes, and gates home feed
 * recommendations while leaving Search and whitelisted channels usable.
 */
object YouTubeStudyModeEngine {

    private const val MAX_TREE_DEPTH = 32
    private const val WATCH_SESSION_GAP_MS = 5_000L
    private val CHANNEL_METADATA_SEPARATORS = charArrayOf('·', '•', '|', '—')
    private val NON_ALNUM_UNICODE_REGEX = Regex("[^\\p{L}\\p{N}]")

    private val sessionLock = Any()
    private var watchSessionStartElapsedMs: Long = -1L
    private var lastWatchSeenElapsedMs: Long = -1L
    private var lastChannelDecision: YouTubeStudyDecision? = null
    private var lastWhitelistKeys: Set<String> = emptySet()

    fun resetWatchSession() {
        synchronized(sessionLock) {
            watchSessionStartElapsedMs = -1L
            lastWatchSeenElapsedMs = -1L
            lastChannelDecision = null
            lastWhitelistKeys = emptySet()
        }
    }

    private fun normalizeUnicodeCompact(raw: String): String {
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        return nfkc.trim()
            .lowercase(Locale.ROOT)
            .removePrefix("@")
            .replace(NON_ALNUM_UNICODE_REGEX, "")
    }

    fun normalizeChannelKey(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val primarySegment = trimmed.split(*CHANNEL_METADATA_SEPARATORS).first().trim()
        var candidate = Normalizer.normalize(primarySegment, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)

        val youtubePrefixMatch = Regex("""(?:youtube\.com|youtu\.be)/(?:@|c/|channel/|user/)?([^/?#]+)""")
            .find(candidate)
        if (youtubePrefixMatch != null) {
            candidate = youtubePrefixMatch.groupValues[1]
        }

        return candidate
            .removePrefix("@")
            .replace(NON_ALNUM_UNICODE_REGEX, "")
    }

    fun extractChannelNameFromContentDescription(contentDesc: String): String? {
        val trimmed = contentDesc.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        val goToChannelPrefix = "go to channel "
        if (lower.startsWith(goToChannelPrefix)) {
            val extracted = trimmed.substring(goToChannelPrefix.length).trim()
            return extracted.takeIf { it.isNotEmpty() }
        }
        if (lower.startsWith("go to ") && lower.endsWith(" channel") && trimmed.length > 14) {
            val extracted = trimmed.substring(6, trimmed.length - 8).trim()
            return extracted.takeIf { it.isNotEmpty() }
        }
        return null
    }

    fun isChannelWhitelisted(
        channelTextOrHandle: String,
        whitelistedNormalizedKeys: Set<String>
    ): Boolean {
        if (whitelistedNormalizedKeys.isEmpty()) return false
        val primaryKey = normalizeChannelKey(channelTextOrHandle)
        if (primaryKey.isNotEmpty() && primaryKey in whitelistedNormalizedKeys) {
            return true
        }
        val compactFull = normalizeUnicodeCompact(channelTextOrHandle)
        return compactFull.isNotEmpty() && compactFull in whitelistedNormalizedKeys
    }

    fun surfaceKeyFor(packageName: String, decision: YouTubeStudyDecision): String = when (decision) {
        is YouTubeStudyDecision.BlockedNonStudyChannel -> {
            val normalized = normalizeChannelKey(decision.channelName)
                .ifEmpty { decision.channelName.trim().lowercase(Locale.ROOT) }
            "$packageName:CHANNEL:$normalized"
        }
        YouTubeStudyDecision.BlockedHomeFeed -> "$packageName:HOME_FEED"
        YouTubeStudyDecision.Allowed -> ""
    }

    fun evaluateScreen(
        analysis: YouTubeScreenAnalysis,
        studyModeEnabled: Boolean,
        blockHomeFeed: Boolean,
        whitelistedNormalizedKeys: Set<String>,
        nowElapsedMs: Long = -1L
    ): YouTubeStudyDecision {
        if (!studyModeEnabled) {
            resetWatchSession()
            return YouTubeStudyDecision.Allowed
        }

        if (analysis.isWatchPage) {
            val channel = analysis.detectedChannelName?.takeIf { it.isNotBlank() }
            if (nowElapsedMs < 0L) {
                if (channel != null) {
                    return if (isChannelWhitelisted(channel, whitelistedNormalizedKeys)) {
                        YouTubeStudyDecision.Allowed
                    } else {
                        YouTubeStudyDecision.BlockedNonStudyChannel(channel)
                    }
                }
                return if (whitelistedNormalizedKeys.isEmpty()) {
                    YouTubeStudyDecision.BlockedNonStudyChannel("YouTube")
                } else {
                    YouTubeStudyDecision.Allowed
                }
            }

            synchronized(sessionLock) {
                val expiredGap = lastWatchSeenElapsedMs >= 0L &&
                    (nowElapsedMs - lastWatchSeenElapsedMs) > WATCH_SESSION_GAP_MS
                if (watchSessionStartElapsedMs < 0L ||
                    expiredGap ||
                    lastWhitelistKeys != whitelistedNormalizedKeys
                ) {
                    watchSessionStartElapsedMs = nowElapsedMs
                    lastChannelDecision = null
                    lastWhitelistKeys = whitelistedNormalizedKeys
                }
                lastWatchSeenElapsedMs = nowElapsedMs

                if (channel != null) {
                    val decision = if (isChannelWhitelisted(channel, whitelistedNormalizedKeys)) {
                        YouTubeStudyDecision.Allowed
                    } else {
                        YouTubeStudyDecision.BlockedNonStudyChannel(channel)
                    }
                    lastChannelDecision = decision
                    return decision
                }

                if (whitelistedNormalizedKeys.isEmpty()) {
                    lastChannelDecision = null
                    return YouTubeStudyDecision.BlockedNonStudyChannel("YouTube")
                }

                // Clear stale channel decision when the watch page exposes no channel node
                // (e.g., fullscreen landscape lectures or Search/Home transitions) so the
                // previous video's block never bleeds onto the next screen.
                lastChannelDecision = null
                return YouTubeStudyDecision.Allowed
            }
        }

        resetWatchSession()
        if (blockHomeFeed && analysis.isHomeTabSelected && !analysis.isSearchActive) {
            return YouTubeStudyDecision.BlockedHomeFeed
        }

        return YouTubeStudyDecision.Allowed
    }

    /**
     * Inspects a YouTube [AccessibilityNodeInfo] window tree using bounded depth traversal and
     * strict `try/finally` node recycling on every obtained child node (caller recycles [root]).
     */
    @Suppress("DEPRECATION")
    fun inspectYouTubeTree(
        root: AccessibilityNodeInfo?,
        rules: ExternalDetectionRules
    ): YouTubeScreenAnalysis {
        if (root == null) {
            return YouTubeScreenAnalysis(
                isWatchPage = false,
                isHomeTabSelected = false,
                isSearchActive = false,
                detectedChannelName = null
            )
        }

        var isWatchPage = false
        var isHomeTabSelected = false
        var isSearchActive = false
        var detectedChannelName: String? = null

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)

        try {
            while (stack.isNotEmpty()) {
                val (node, depth) = stack.removeLast()
                try {
                    val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                    val desc = node.contentDescription?.toString().orEmpty()
                    val text = node.text?.toString().orEmpty()
                    val descLower = desc.lowercase(Locale.ROOT)
                    val textLower = text.lowercase(Locale.ROOT)

                    if (!isWatchPage && rules.youtubeWatchPlayerIds.any { viewId.contains(it) }) {
                        isWatchPage = true
                    }

                    if (!isHomeTabSelected &&
                        node.isSelected &&
                        (descLower == "home" || textLower == "home" || viewId.contains("home_tab"))
                    ) {
                        isHomeTabSelected = true
                    }

                    if (!isSearchActive) {
                        val matchesSearchId = rules.youtubeSearchNodeIds.any { viewId.contains(it) }
                        val isFocusedInput = node.isFocused &&
                            node.className?.toString()?.contains("EditText", ignoreCase = true) == true
                        val isVisibleSearchQuery = viewId.contains("search_query") &&
                            node.isVisibleToUser &&
                            (text.isNotBlank() || desc.isNotBlank())
                        if ((matchesSearchId && (isFocusedInput || node.isFocused || viewId.contains("search_edit_text"))) ||
                            (viewId.contains("search_edit_text") && node.isVisibleToUser) ||
                            isVisibleSearchQuery
                        ) {
                            isSearchActive = true
                        }
                    }

                    if (detectedChannelName == null) {
                        val fromDesc = extractChannelNameFromContentDescription(desc)
                        if (fromDesc != null) {
                            detectedChannelName = fromDesc
                        } else if (rules.youtubeChannelNodeIds.any { viewId.contains(it) }) {
                            val candidate = text.ifBlank { desc }.trim()
                            if (candidate.isNotEmpty() && !ShortsDetectionRules.isNoisySeekbarId(viewId, rules)) {
                                detectedChannelName = candidate
                            }
                        }
                    }

                    if (depth < MAX_TREE_DEPTH) {
                        val childCount = node.childCount
                        for (i in childCount - 1 downTo 0) {
                            val child = node.getChild(i) ?: continue
                            stack.addLast(child to depth + 1)
                        }
                    }
                } finally {
                    if (node !== root) {
                        node.recycle()
                    }
                }
            }
        } finally {
            while (stack.isNotEmpty()) {
                val (remaining, _) = stack.removeLast()
                if (remaining !== root) {
                    runCatching { remaining.recycle() }
                }
            }
        }

        return YouTubeScreenAnalysis(
            isWatchPage = isWatchPage,
            isHomeTabSelected = isHomeTabSelected,
            isSearchActive = isSearchActive,
            detectedChannelName = detectedChannelName
        )
    }
}
