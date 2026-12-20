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
                    return YouTubeStudyDecision.BlockedNonStudyChannel("YouTube")
                }

                return lastChannelDecision ?: YouTubeStudyDecision.Allowed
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
