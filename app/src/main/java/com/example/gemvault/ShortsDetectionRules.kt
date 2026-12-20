package com.example.gemvault

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import org.json.JSONObject
import java.util.Locale

data class RectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
}

data class ExternalDetectionRules(
    val noisySeekbarViewIds: Set<String> = DEFAULT_NOISY_SEEKBAR_IDS,
    val settingsPackages: Set<String> = DEFAULT_SETTINGS_PACKAGES,
    val youtubePackages: Set<String> = setOf(ShortsDetectionRules.YOUTUBE_PACKAGE),
    val youtubePlayerContainerIds: List<String> = DEFAULT_YT_CONTAINER_IDS,
    val youtubeChannelNodeIds: List<String> = DEFAULT_YT_CHANNEL_IDS,
    val youtubeWatchPlayerIds: List<String> = DEFAULT_YT_WATCH_IDS,
    val youtubeSearchNodeIds: List<String> = DEFAULT_YT_SEARCH_IDS,
    val instagramPackages: Set<String> = setOf(
        ShortsDetectionRules.INSTAGRAM_PACKAGE,
        ShortsDetectionRules.INSTAGRAM_LITE_PACKAGE
    ),
    val instagramPlayerContainerIds: List<String> = DEFAULT_IG_CONTAINER_IDS,
    val facebookPackages: Set<String> = setOf(
        ShortsDetectionRules.FACEBOOK_PACKAGE,
        ShortsDetectionRules.FACEBOOK_LITE_PACKAGE
    ),
    val facebookPlayerContainerIds: List<String> = DEFAULT_FB_CONTAINER_IDS,
    val snapchatPackages: Set<String> = setOf(ShortsDetectionRules.SNAPCHAT_PACKAGE),
    val snapchatPlayerContainerIds: List<String> = DEFAULT_SNAP_CONTAINER_IDS,
    val xPackages: Set<String> = setOf(
        ShortsDetectionRules.X_PACKAGE,
        ShortsDetectionRules.X_LITE_PACKAGE
    ),
    val browserUrlBarIds: Map<String, List<String>> = DEFAULT_BROWSER_URL_BAR_IDS
) {
    val allDeepInspectionPackages: Set<String>
        get() = youtubePackages +
            instagramPackages +
            facebookPackages +
            snapchatPackages +
            xPackages +
            settingsPackages +
            browserUrlBarIds.keys

    companion object {
        val DEFAULT_NOISY_SEEKBAR_IDS = setOf(
            "reel_time_bar",
            "time_bar_view",
            "scrubber_time_bar",
            "reel_progress_bar"
        )
        val DEFAULT_SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.oplus.safecenter"
        )
        val DEFAULT_YT_CONTAINER_IDS = listOf(
            "reel_recycler",
            "reel_player_page_container",
            "reel_watch_player",
            "reel_watch_fragment_root",
            "reel_player_overlay_container",
            "shorts_player",
            "shorts_viewer",
            "reel_viewer"
        )
        val DEFAULT_YT_CHANNEL_IDS = listOf(
            "channel_name",
            "owner_text",
            "channel_title",
            "author",
            "watch_metadata_channel_name"
        )
        val DEFAULT_YT_WATCH_IDS = listOf(
            "watch_player",
            "player_view",
            "next_gen_watch_layout",
            "watch_while_time_bar_view"
        )
        val DEFAULT_YT_SEARCH_IDS = listOf(
            "search_edit_text",
            "search_query",
            "menu_search"
        )
        val DEFAULT_IG_CONTAINER_IDS = listOf(
            "clips_viewer_view_pager",
            "clips_video_container",
            "clips_media_component",
            "clips_viewer_root"
        )
        val DEFAULT_FB_CONTAINER_IDS = listOf(
            "fb_shorts_viewer",
            "reels_viewer_container",
            "fb_shorts_video_container"
        )
        val DEFAULT_SNAP_CONTAINER_IDS = listOf(
            "spotlight_opera_view",
            "opera_page_view",
            "spotlight_player"
        )
        val DEFAULT_BROWSER_URL_BAR_IDS: Map<String, List<String>> = mapOf(
            "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
            "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
            "com.chrome.dev" to listOf("com.chrome.dev:id/url_bar"),
            "com.chrome.canary" to listOf("com.chrome.canary:id/url_bar"),
            "com.google.android.apps.chrome" to listOf("com.google.android.apps.chrome:id/url_bar"),
            "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
            "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
            "com.kiwibrowser.browser" to listOf("com.kiwibrowser.browser:id/url_bar"),
            "org.mozilla.firefox" to listOf(
                "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
                "org.mozilla.firefox:id/url_bar_title"
            ),
            "org.mozilla.fenix" to listOf(
                "org.mozilla.fenix:id/mozac_browser_toolbar_url_view",
                "org.mozilla.fenix:id/url_bar_title"
            ),
            "org.mozilla.firefox_beta" to listOf(
                "org.mozilla.firefox_beta:id/mozac_browser_toolbar_url_view",
                "org.mozilla.firefox_beta:id/url_bar_title"
            ),
            "com.sec.android.app.sbrowser" to listOf("com.sec.android.app.sbrowser:id/location_bar_edit_text"),
            "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
            "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput")
        )

        fun loadFromAssets(context: Context): ExternalDetectionRules {
            val parsed = runCatching {
                val jsonText = context.assets.open("detection_rules.json")
                    .bufferedReader()
                    .use { it.readText() }
                parseJson(jsonText)
            }.getOrElse { ExternalDetectionRules() }
            return parsed.copy(
                settingsPackages = parsed.settingsPackages + resolveSystemSettingsPackages(context)
            )
        }

        private fun resolveSystemSettingsPackages(context: Context): Set<String> {
            val packageManager = context.packageManager
            val appDetailsIntent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
            val intents = listOf(
                Intent(Settings.ACTION_SETTINGS),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                appDetailsIntent
            )
            return buildSet {
                for (intent in intents) {
                    val handlers = runCatching {
                        packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    }.getOrDefault(emptyList())
                    for (handler in handlers) {
                        val activity = handler.activityInfo ?: continue
                        val packageName = activity.packageName ?: continue
                        if (packageName == context.packageName ||
                            ShortsDetectionRules.isPackageInstaller(packageName)
                        ) {
                            continue
                        }
                        val applicationInfo = activity.applicationInfo ?: continue
                        val systemFlags = ApplicationInfo.FLAG_SYSTEM or
                            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
                        if ((applicationInfo.flags and systemFlags) != 0) {
                            add(packageName)
                        }
                    }
                }
            }
        }

        fun parseJson(jsonText: String): ExternalDetectionRules {
            val root = JSONObject(jsonText)
            fun JSONObject.stringList(key: String): List<String> {
                val arr = optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotBlank() } }
            }

            val ytObj = root.optJSONObject("youtube")
            val igObj = root.optJSONObject("instagram")
            val fbObj = root.optJSONObject("facebook")
            val snapObj = root.optJSONObject("snapchat")
            val xObj = root.optJSONObject("x") ?: root.optJSONObject("twitter")
            val browsersObj = root.optJSONObject("browsers")

            val browserMap = if (browsersObj != null) {
                buildMap {
                    val keys = browsersObj.keys()
                    while (keys.hasNext()) {
                        val pkg = keys.next()
                        val ids = browsersObj.stringList(pkg)
                        if (ids.isNotEmpty()) put(pkg, ids)
                    }
                }
            } else {
                DEFAULT_BROWSER_URL_BAR_IDS
            }

            return ExternalDetectionRules(
                noisySeekbarViewIds = root.stringList("noisySeekbarViewIds").toSet()
                    .ifEmpty { DEFAULT_NOISY_SEEKBAR_IDS },
                settingsPackages = root.stringList("settingsPackages").toSet()
                    .ifEmpty { DEFAULT_SETTINGS_PACKAGES },
                youtubePackages = ytObj?.stringList("packages")?.toSet()
                    ?.ifEmpty { setOf(ShortsDetectionRules.YOUTUBE_PACKAGE) }
                    ?: setOf(ShortsDetectionRules.YOUTUBE_PACKAGE),
                youtubePlayerContainerIds = ytObj?.stringList("playerContainerIds")
                    ?.ifEmpty { DEFAULT_YT_CONTAINER_IDS } ?: DEFAULT_YT_CONTAINER_IDS,
                youtubeChannelNodeIds = ytObj?.stringList("channelNodeIds")
                    ?.ifEmpty { DEFAULT_YT_CHANNEL_IDS } ?: DEFAULT_YT_CHANNEL_IDS,
                youtubeWatchPlayerIds = ytObj?.stringList("watchPlayerIds")
                    ?.ifEmpty { DEFAULT_YT_WATCH_IDS } ?: DEFAULT_YT_WATCH_IDS,
                youtubeSearchNodeIds = ytObj?.stringList("searchNodeIds")
                    ?.ifEmpty { DEFAULT_YT_SEARCH_IDS } ?: DEFAULT_YT_SEARCH_IDS,
                instagramPackages = igObj?.stringList("packages")?.toSet()
                    ?.ifEmpty { setOf(ShortsDetectionRules.INSTAGRAM_PACKAGE, ShortsDetectionRules.INSTAGRAM_LITE_PACKAGE) }
                    ?: setOf(ShortsDetectionRules.INSTAGRAM_PACKAGE, ShortsDetectionRules.INSTAGRAM_LITE_PACKAGE),
                instagramPlayerContainerIds = igObj?.stringList("playerContainerIds")
                    ?.ifEmpty { DEFAULT_IG_CONTAINER_IDS } ?: DEFAULT_IG_CONTAINER_IDS,
                facebookPackages = fbObj?.stringList("packages")?.toSet()
                    ?.ifEmpty { setOf(ShortsDetectionRules.FACEBOOK_PACKAGE, ShortsDetectionRules.FACEBOOK_LITE_PACKAGE) }
                    ?: setOf(ShortsDetectionRules.FACEBOOK_PACKAGE, ShortsDetectionRules.FACEBOOK_LITE_PACKAGE),
                facebookPlayerContainerIds = fbObj?.stringList("playerContainerIds")
                    ?.ifEmpty { DEFAULT_FB_CONTAINER_IDS } ?: DEFAULT_FB_CONTAINER_IDS,
                snapchatPackages = snapObj?.stringList("packages")?.toSet()
                    ?.ifEmpty { setOf(ShortsDetectionRules.SNAPCHAT_PACKAGE) }
                    ?: setOf(ShortsDetectionRules.SNAPCHAT_PACKAGE),
                snapchatPlayerContainerIds = snapObj?.stringList("playerContainerIds")
                    ?.ifEmpty { DEFAULT_SNAP_CONTAINER_IDS } ?: DEFAULT_SNAP_CONTAINER_IDS,
                xPackages = xObj?.stringList("packages")?.toSet()
                    ?.ifEmpty { setOf(ShortsDetectionRules.X_PACKAGE, ShortsDetectionRules.X_LITE_PACKAGE) }
                    ?: setOf(ShortsDetectionRules.X_PACKAGE, ShortsDetectionRules.X_LITE_PACKAGE),
                browserUrlBarIds = browserMap
            )
        }
    }
}

/**
 * Pure matching predicates and bounds checks used by [ShortsBlockerService] to detect
 * YouTube Shorts, Instagram Reels, Facebook Reels, Snapchat Spotlight, and protected
 * settings/uninstaller screens without false positives.
 */
object ShortsDetectionRules {

    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val INSTAGRAM_PACKAGE = "com.instagram.android"
    const val INSTAGRAM_LITE_PACKAGE = "com.instagram.lite"
    const val FACEBOOK_PACKAGE = "com.facebook.katana"
    const val FACEBOOK_LITE_PACKAGE = "com.facebook.lite"
    const val SNAPCHAT_PACKAGE = "com.snapchat.android"
    const val X_PACKAGE = "com.twitter.android"
    const val X_LITE_PACKAGE = "com.twitter.android.lite"

    const val MIN_PLAYER_COVERAGE_RATIO = 0.45f

    private val SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter"
    )

    private val CANDIDATE_PLAYER_CONTAINERS = setOf(
        "reel_recycler",
        "reel_player_page_container",
        "reel_watch_player",
        "clips_viewer_view_pager",
        "clips_video_container",
        "clips_media_component",
        "clips_viewer_root",
        "fb_shorts_viewer",
        "reels_viewer_container",
        "spotlight_opera_view",
        "opera_page_view"
    )

    fun isPackageInstaller(packageName: String): Boolean =
        packageName.contains("packageinstaller", ignoreCase = true)

    fun isSettingsPackage(
        packageName: String,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean = packageName in SETTINGS_PACKAGES || packageName in rules.settingsPackages

    private val TAMPER_PHRASES = listOf(
        "uninstall",
        "force stop",
        "deactivate",
        "device admin",
        "clear storage",
        "clear data"
    )
    private val STOP_WORD_REGEX = Regex("\\bstop\\b")

    fun isDeviceAdminActivationScreen(texts: Iterable<String>): Boolean {
        var sawActivate = false
        for (raw in texts) {
            val lower = raw.trim().lowercase(Locale.ROOT)
            if (lower.isEmpty()) continue
            if (lower.contains("deactivate")) return false
            if (lower.contains("activate device admin") || lower.contains("activate this device admin")) {
                sawActivate = true
            }
        }
        return sawActivate
    }

    fun isSettingsTamperScreen(texts: Iterable<String>): Boolean {
        if (isDeviceAdminActivationScreen(texts)) return false
        var sawGemVault = false
        var sawTamper = false
        var sawAccessibilityContext = false
        var sawStopWord = false
        for (raw in texts) {
            val lower = raw.trim().lowercase(Locale.ROOT)
            if (lower.isEmpty()) continue
            if (lower.contains("gemvault")) sawGemVault = true
            if (lower.contains("accessibility") || lower == "stop" || lower.contains("stop gemvault")) {
                sawAccessibilityContext = true
            }
            if (TAMPER_PHRASES.any { lower.contains(it) }) {
                sawTamper = true
            }
            if (STOP_WORD_REGEX.containsMatchIn(lower)) {
                sawStopWord = true
            }
        }
        return sawGemVault && (sawTamper || (sawAccessibilityContext && sawStopWord))
    }

    fun isNoisySeekbarId(
        viewId: String,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        if (viewId.isBlank()) return false
        val lower = viewId.lowercase(Locale.ROOT)
        return rules.noisySeekbarViewIds.any { lower.contains(it) }
    }

    fun isCandidatePlayerContainer(
        viewId: String,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        if (viewId.isBlank()) return false
        val lower = viewId.lowercase(Locale.ROOT)
        return CANDIDATE_PLAYER_CONTAINERS.any { lower.contains(it) } ||
            rules.youtubePlayerContainerIds.any { lower.contains(it.lowercase(Locale.ROOT)) } ||
            rules.instagramPlayerContainerIds.any { lower.contains(it.lowercase(Locale.ROOT)) } ||
            rules.facebookPlayerContainerIds.any { lower.contains(it.lowercase(Locale.ROOT)) } ||
            rules.snapchatPlayerContainerIds.any { lower.contains(it.lowercase(Locale.ROOT)) }
    }

    /**
     * Ensures candidate player containers cover at least [minRatio] (default 60%) of the
     * parent window bounds so inline Home feed shelves/carousels never false-positive.
     */
    fun coversRequiredWindowBounds(
        nodeBounds: RectBounds,
        windowBounds: RectBounds,
        minRatio: Float = MIN_PLAYER_COVERAGE_RATIO
    ): Boolean {
        val windowArea = windowBounds.area
        if (windowArea <= 0L) return true
        val interLeft = maxOf(nodeBounds.left, windowBounds.left)
        val interTop = maxOf(nodeBounds.top, windowBounds.top)
        val interRight = minOf(nodeBounds.right, windowBounds.right)
        val interBottom = minOf(nodeBounds.bottom, windowBounds.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return false
        val interArea = (interRight - interLeft).toLong() * (interBottom - interTop).toLong()
        return (interArea.toFloat() / windowArea.toFloat()) >= minRatio
    }

    /**
     * Returns `true` if the node belongs to the YouTube Shorts player or an actively selected
     * Shorts tab/filter, while avoiding false positives on Home feed shelves and upload menus.
     */
    fun matchesShortsNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean
    ): Boolean = matchesShortsNode(viewId, contentDesc, text, isSelected, null, null, ExternalDetectionRules())

    fun matchesShortsNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean,
        nodeBounds: RectBounds?,
        windowBounds: RectBounds?,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        val id = viewId.lowercase(Locale.ROOT)
        val desc = contentDesc.lowercase(Locale.ROOT)
        val label = text.lowercase(Locale.ROOT)

        if ((desc == "shorts" || desc.startsWith("shorts, ") || label == "shorts") && isSelected) {
            return true
        }

        if (isCandidatePlayerContainer(id, rules)) {
            if (nodeBounds != null && windowBounds != null &&
                !coversRequiredWindowBounds(nodeBounds, windowBounds)
            ) {
                return false
            }
            if (id.contains("reel_player_page_container") || id.contains("reel_watch_player")) {
                return true
            }
            // Note: `reel_recycler` on Home feed is never >= 45% unless inside full-screen Shorts pager
            if (id.contains("reel_recycler")) {
                return nodeBounds != null && windowBounds != null
            }
            if (rules.youtubePlayerContainerIds.any { id.contains(it.lowercase(Locale.ROOT)) }) {
                return true
            }
        }

        val isKnownShortsPlayerId = id.contains("reel_watch") ||
            id.contains("reel_player") ||
            id.contains("reel_dyn_") ||
            id.contains("reel_progress_bar") ||
            id.contains("shorts_player") ||
            id.contains("shorts_viewer") ||
            id.contains("reel_viewer")

        if (isKnownShortsPlayerId) {
            return true
        }

        if ((id.contains("reel") || id.contains("shorts")) &&
            !id.contains("shelf") &&
            !id.contains("tab") &&
            !id.contains("chip") &&
            !id.contains("guide")
        ) {
            if (id.contains("player") ||
                id.contains("viewer") ||
                id.contains("watch") ||
                id.contains("overlay")
            ) {
                return true
            }
        }

        return desc.contains("like this short") ||
            desc.contains("dislike this short") ||
            desc.contains("remix this short") ||
            desc.contains("comment on this short") ||
            label.contains("like this short") ||
            label.contains("dislike this short") ||
            label.contains("remix this short") ||
            label.contains("comment on this short")
    }

    /**
     * Returns `true` if the node belongs to Instagram's Reels viewer or an actively selected
     * Reels tab, without matching Instagram Stories (`reel_viewer_root`).
     */
    fun matchesReelsNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean
    ): Boolean = matchesReelsNode(viewId, contentDesc, text, isSelected, null, null, ExternalDetectionRules())

    fun matchesReelsNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean,
        nodeBounds: RectBounds?,
        windowBounds: RectBounds?,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        val id = viewId.lowercase(Locale.ROOT)
        val desc = contentDesc.lowercase(Locale.ROOT)
        val label = text.lowercase(Locale.ROOT)

        if (id.contains("reel_viewer_root")) {
            return false
        }

        if ((desc == "reels" || desc == "reels tab" || label == "reels") && isSelected) {
            return true
        }

        if (isCandidatePlayerContainer(id, rules) &&
            nodeBounds != null &&
            windowBounds != null &&
            !coversRequiredWindowBounds(nodeBounds, windowBounds)
        ) {
            return false
        }

        return rules.instagramPlayerContainerIds.any { id.contains(it.lowercase(Locale.ROOT)) } ||
            id.contains("clips_video_container") ||
            id.contains("clips_viewer_view_pager") ||
            id.contains("clips_media_component") ||
            id.contains("clips_viewer_root") ||
            id.contains("clips_viewer") ||
            id.contains("clips_ufi")
    }

    fun matchesFacebookReelsNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean,
        nodeBounds: RectBounds? = null,
        windowBounds: RectBounds? = null,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        val id = viewId.lowercase(Locale.ROOT)
        val desc = contentDesc.lowercase(Locale.ROOT)
        val label = text.lowercase(Locale.ROOT)

        if ((desc == "reels" || label == "reels") && isSelected) {
            return true
        }

        if (isCandidatePlayerContainer(id, rules) &&
            nodeBounds != null &&
            windowBounds != null &&
            !coversRequiredWindowBounds(nodeBounds, windowBounds)
        ) {
            return false
        }

        return rules.facebookPlayerContainerIds.any { id.contains(it.lowercase(Locale.ROOT)) } ||
            id.contains("fb_shorts_viewer") ||
            id.contains("fb_shorts_video_container") ||
            id.contains("reels_viewer_container") ||
            id.contains("reels_viewer") ||
            desc.contains("like this reel") ||
            desc.contains("comment on reel")
    }

    fun matchesSnapchatSpotlightNode(
        viewId: String,
        contentDesc: String,
        text: String,
        isSelected: Boolean,
        nodeBounds: RectBounds? = null,
        windowBounds: RectBounds? = null,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): Boolean {
        val id = viewId.lowercase(Locale.ROOT)
        val desc = contentDesc.lowercase(Locale.ROOT)
        val label = text.lowercase(Locale.ROOT)

        if ((desc == "spotlight" || label == "spotlight") && isSelected) {
            return true
        }

        if (isCandidatePlayerContainer(id, rules) &&
            nodeBounds != null &&
            windowBounds != null &&
            !coversRequiredWindowBounds(nodeBounds, windowBounds)
        ) {
            return false
        }

        return rules.snapchatPlayerContainerIds.any { id.contains(it.lowercase(Locale.ROOT)) } ||
            id.contains("spotlight_opera_view") ||
            id.contains("opera_page_view") ||
            id.contains("spotlight_player") ||
            id.contains("spotlight_feed") ||
            desc.contains("spotlight snap")
    }
}
