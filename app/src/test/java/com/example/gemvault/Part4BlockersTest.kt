package com.example.gemvault

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.blocker.AntiTripleTapPhase
import com.example.gemvault.blocker.AntiTripleTapStateMachine
import com.example.gemvault.blocker.AppWindowInfo
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.BrowserBlockDecision
import com.example.gemvault.blocker.BrowserBlockReason
import com.example.gemvault.blocker.BrowserBlockerEngine
import com.example.gemvault.blocker.EscalationAction
import com.example.gemvault.blocker.MultiWindowDetector
import com.example.gemvault.blocker.MultiWindowGuard
import com.example.gemvault.blocker.MultiWindowMode
import com.example.gemvault.blocker.PatternBreakDecision
import com.example.gemvault.blocker.PatternBreakTracker
import com.example.gemvault.blocker.StudyModeExitAction
import com.example.gemvault.blocker.StudyModeSoftBackTracker
import com.example.gemvault.blocker.YouTubeScreenAnalysis
import com.example.gemvault.blocker.YouTubeStudyDecision
import com.example.gemvault.blocker.YouTubeStudyModeEngine
import com.example.gemvault.overlay.AppBlockerInterceptor
import com.example.gemvault.overlay.BlockOverlayController
import com.example.gemvault.overlay.BlockOverlayPayload
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.ui.common.ScheduleDayBits
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Part4BlockersTest {

    @Test
    fun browserBlocker_blocksWebShortsCustomSitesAdultContent_andEnforcesStudyWhitelist() {
        val rules = listOf(
            WebsiteRuleEntity(pattern = "reddit.com", ruleType = WebsiteRuleType.BLOCK),
            WebsiteRuleEntity(pattern = "ncert.nic.in", ruleType = WebsiteRuleType.STUDY_WHITELIST)
        )

        // Web Shorts & Reels blocked across mobile & desktop web URLs
        val ytShort = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "m.youtube.com/shorts/abc123",
            blockWebShortForm = true,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList()
        )
        assertTrue(ytShort is BrowserBlockDecision.Blocked)
        assertEquals(BrowserBlockReason.WEB_SHORT_FORM, (ytShort as BrowserBlockDecision.Blocked).reason)

        val igReel = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://www.instagram.com/reel/xyz/",
            blockWebShortForm = true,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList()
        )
        assertEquals(BrowserBlockReason.WEB_SHORT_FORM, (igReel as BrowserBlockDecision.Blocked).reason)

        // Custom block matches subdomains
        val redditSub = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "old.reddit.com/r/jee",
            blockWebShortForm = false,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = rules
        )
        assertEquals(BrowserBlockReason.CUSTOM_BLOCKED_SITE, (redditSub as BrowserBlockDecision.Blocked).reason)

        // Adult filter blocks explicit domains/tokens but spares legitimate biology/NEET study URLs
        val adult = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://www.pornhub.com/video",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = true,
            rules = rules
        )
        assertEquals(BrowserBlockReason.ADULT_CONTENT, (adult as BrowserBlockDecision.Blocked).reason)

        val biologyStudy = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://ncert.nic.in/textbook/biology-human-reproduction",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = true,
            adultFilterEnabled = true,
            rules = rules
        )
        assertEquals(BrowserBlockDecision.Allowed, biologyStudy)

        // Browser Study Mode default-denies sites outside STUDY_WHITELIST
        val nonStudy = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://chess.com/play",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = true,
            adultFilterEnabled = false,
            rules = rules
        )
        assertEquals(BrowserBlockReason.NOT_IN_STUDY_WHITELIST, (nonStudy as BrowserBlockDecision.Blocked).reason)

        // Multi-word search bar draft typing is not treated as a blocked URL
        val typingSearch = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "electrostatics gauss law lecture",
            blockWebShortForm = true,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = true,
            adultFilterEnabled = true,
            rules = rules
        )
        assertEquals(BrowserBlockDecision.Allowed, typingSearch)
    }

    @Test
    fun youtubeStudyMode_normalizesChannels_parsesDescriptions_andGatesNonStudyVideos() {
        assertEquals("physicswallah", YouTubeStudyModeEngine.normalizeChannelKey("@PhysicsWallah"))
        assertEquals("physicswallah", YouTubeStudyModeEngine.normalizeChannelKey("Physics Wallah"))
        assertEquals(
            "physicswallah",
            YouTubeStudyModeEngine.normalizeChannelKey("https://www.youtube.com/@PhysicsWallah/videos")
        )

        assertEquals(
            "Khan Academy",
            YouTubeStudyModeEngine.extractChannelNameFromContentDescription("Go to channel Khan Academy")
        )

        val whitelist = setOf("physicswallah", "khanacademy")
        assertTrue(YouTubeStudyModeEngine.isChannelWhitelisted("Physics Wallah · 12M subscribers", whitelist))
        assertFalse(YouTubeStudyModeEngine.isChannelWhitelisted("MrBeast", whitelist))

        val allowedWatch = YouTubeStudyModeEngine.evaluateScreen(
            analysis = YouTubeScreenAnalysis(
                isWatchPage = true,
                isHomeTabSelected = false,
                isSearchActive = false,
                detectedChannelName = "Physics Wallah"
            ),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist
        )
        assertEquals(YouTubeStudyDecision.Allowed, allowedWatch)

        val blockedWatch = YouTubeStudyModeEngine.evaluateScreen(
            analysis = YouTubeScreenAnalysis(
                isWatchPage = true,
                isHomeTabSelected = false,
                isSearchActive = false,
                detectedChannelName = "Random Vlogs"
            ),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist
        )
        assertTrue(blockedWatch is YouTubeStudyDecision.BlockedNonStudyChannel)

        val homeBlocked = YouTubeStudyModeEngine.evaluateScreen(
            analysis = YouTubeScreenAnalysis(
                isWatchPage = false,
                isHomeTabSelected = true,
                isSearchActive = false,
                detectedChannelName = null
            ),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist
        )
        assertEquals(YouTubeStudyDecision.BlockedHomeFeed, homeBlocked)

        val searchAllowed = YouTubeStudyModeEngine.evaluateScreen(
            analysis = YouTubeScreenAnalysis(
                isWatchPage = false,
                isHomeTabSelected = true,
                isSearchActive = true,
                detectedChannelName = null
            ),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist
        )
        assertEquals(YouTubeStudyDecision.Allowed, searchAllowed)
    }

    @Test
    fun youtubeStudyMode_allowsFullscreenNullChannelWhenWhitelistNonEmpty_andBlocksEmptyOrNonWhitelisted() {
        YouTubeStudyModeEngine.resetWatchSession()
        val whitelist = setOf("physicswallah", "khanacademy")

        val nullChannelAnalysis = YouTubeScreenAnalysis(
            isWatchPage = true,
            isHomeTabSelected = false,
            isSearchActive = false,
            detectedChannelName = null
        )

        // Stateless (nowElapsedMs < 0): null channel is allowed when whitelist is non-empty
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist
            )
        )

        // Timed session past 1.5s: fullscreen watch page without channel node remains allowed
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist,
                nowElapsedMs = 1_000L
            )
        )
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist,
                nowElapsedMs = 5_000L
            )
        )

        // Non-whitelisted channel is blocked immediately, and stale block is cleared when channel node disappears
        // (e.g. fullscreen landscape lecture or Search/Home transition) when whitelist is non-empty.
        val blockedChannel = YouTubeStudyModeEngine.evaluateScreen(
            analysis = nullChannelAnalysis.copy(detectedChannelName = "Random Vlogs"),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist,
            nowElapsedMs = 6_000L
        )
        assertEquals(YouTubeStudyDecision.BlockedNonStudyChannel("Random Vlogs"), blockedChannel)
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist,
                nowElapsedMs = 7_000L
            )
        )

        // Leaving watch page to Search resets session and stays allowed
        val blockedAgain = YouTubeStudyModeEngine.evaluateScreen(
            analysis = nullChannelAnalysis.copy(detectedChannelName = "Random Vlogs"),
            studyModeEnabled = true,
            blockHomeFeed = true,
            whitelistedNormalizedKeys = whitelist,
            nowElapsedMs = 8_000L
        )
        assertEquals(YouTubeStudyDecision.BlockedNonStudyChannel("Random Vlogs"), blockedAgain)
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = YouTubeScreenAnalysis(
                    isWatchPage = false,
                    isHomeTabSelected = false,
                    isSearchActive = true,
                    detectedChannelName = null
                ),
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist,
                nowElapsedMs = 8_500L
            )
        )
        // Re-entering fullscreen watch page after Search with null channel stays Allowed
        assertEquals(
            YouTubeStudyDecision.Allowed,
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = whitelist,
                nowElapsedMs = 9_000L
            )
        )

        // Empty whitelist blocks watch pages even when channel is null
        YouTubeStudyModeEngine.resetWatchSession()
        assertEquals(
            YouTubeStudyDecision.BlockedNonStudyChannel("YouTube"),
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = emptySet(),
                nowElapsedMs = 1_000L
            )
        )
        assertEquals(
            YouTubeStudyDecision.BlockedNonStudyChannel("YouTube"),
            YouTubeStudyModeEngine.evaluateScreen(
                analysis = nullChannelAnalysis,
                studyModeEnabled = true,
                blockHomeFeed = true,
                whitelistedNormalizedKeys = emptySet()
            )
        )
        YouTubeStudyModeEngine.resetWatchSession()
    }

    @Test
    fun multiWindowDetector_detectsSplitScreenAndFloatingWindows_whilePreservingUpiSafety() {
        val screen = RectBounds(0, 0, 1080, 2400)

        // Normal fullscreen (> 88%) -> FULLSCREEN, no violation
        val normalWindows = listOf(
            AppWindowInfo("com.google.android.youtube", RectBounds(0, 80, 1080, 2340))
        )
        assertEquals(MultiWindowMode.FULLSCREEN, MultiWindowDetector.classify(normalWindows, screen))
        assertNull(
            MultiWindowDetector.detectViolation(
                windows = normalWindows,
                screenBounds = screen,
                blockSplitScreen = true,
                blockFloatingWindow = true,
                isPackageRestricted = { it == ShortsDetectionRules.YOUTUBE_PACKAGE }
            )
        )

        // Split screen (2 panes) with a restricted package
        val splitWindows = listOf(
            AppWindowInfo("xyz.penpencil.physicswala", RectBounds(0, 80, 1080, 1180)),
            AppWindowInfo("com.google.android.youtube", RectBounds(0, 1200, 1080, 2340))
        )
        assertEquals(MultiWindowMode.SPLIT_SCREEN, MultiWindowDetector.classify(splitWindows, screen))
        val splitViolation = MultiWindowDetector.detectViolation(
            windows = splitWindows,
            screenBounds = screen,
            blockSplitScreen = true,
            blockFloatingWindow = false,
            isPackageRestricted = { it == ShortsDetectionRules.YOUTUBE_PACKAGE }
        )
        assertNotNull(splitViolation)
        assertEquals("com.google.android.youtube", splitViolation!!.offendingWindow.packageName)

        // Floating / PiP window (< 88%) with restricted Instagram
        val floatingWindows = listOf(
            AppWindowInfo("com.instagram.android", RectBounds(140, 400, 940, 1600))
        )
        assertEquals(MultiWindowMode.FLOATING_OR_PIP, MultiWindowDetector.classify(floatingWindows, screen))
        val floatViolation = MultiWindowDetector.detectViolation(
            windows = floatingWindows,
            screenBounds = screen,
            blockSplitScreen = false,
            blockFloatingWindow = true,
            isPackageRestricted = { it == ShortsDetectionRules.INSTAGRAM_PACKAGE }
        )
        assertNotNull(floatViolation)

        // Banking & UPI apps are ALWAYS exempt even in split/floating mode
        val gpayFloating = listOf(
            AppWindowInfo("com.google.android.apps.nbu.paisa.user", RectBounds(140, 400, 940, 1600))
        )
        assertNull(
            MultiWindowDetector.detectViolation(
                windows = gpayFloating,
                screenBounds = screen,
                blockSplitScreen = true,
                blockFloatingWindow = true,
                isPackageRestricted = { true }
            )
        )
    }

    @Test
    fun antiTripleTapStateMachine_and_patternBreakTracker_behaveDeterministically() {
        val fsm = AntiTripleTapStateMachine()
        val firstHit = fsm.onShortsDetected(ShortFormPlatform.YT_SHORTS, nowElapsedMs = 1_000L)
        assertEquals(EscalationAction.DISPATCH_BACK_AND_SCHEDULE_CHECK, firstHit.action)
        assertEquals(350L, firstHit.verificationDelayMs)
        assertEquals(AntiTripleTapPhase.VERIFYING_BACK_1, fsm.currentPhase(ShortFormPlatform.YT_SHORTS))

        // Burst event while waiting should not fire another Back early
        assertEquals(
            EscalationAction.DO_NOTHING,
            fsm.onShortsDetected(ShortFormPlatform.YT_SHORTS, nowElapsedMs = 1_100L).action
        )

        // Verification #1: still present -> Back #2
        val check1 = fsm.onVerificationCheck(ShortFormPlatform.YT_SHORTS, stillDetected = true, nowElapsedMs = 1_350L)
        assertEquals(EscalationAction.DISPATCH_BACK_AND_SCHEDULE_CHECK, check1.action)
        assertEquals(AntiTripleTapPhase.VERIFYING_BACK_2, fsm.currentPhase(ShortFormPlatform.YT_SHORTS))

        // Verification #2: still bypassed -> 2s opaque shield + Home escalation
        val check2 = fsm.onVerificationCheck(ShortFormPlatform.YT_SHORTS, stillDetected = true, nowElapsedMs = 1_700L)
        assertEquals(EscalationAction.ESCALATE_SHIELD_AND_HOME, check2.action)
        assertEquals(2_000L, check2.shieldDurationMs)
        assertEquals(AntiTripleTapPhase.ESCALATED_SHIELD, fsm.currentPhase(ShortFormPlatform.YT_SHORTS))

        // After clean exit -> resets to IDLE
        val exitCheck = fsm.onVerificationCheck(ShortFormPlatform.IG_REELS, stillDetected = false, nowElapsedMs = 2_000L)
        assertEquals(EscalationAction.DO_NOTHING, exitCheck.action)

        // Pattern-Break allows 1st video, blocks on swipe or signature change
        val pb = PatternBreakTracker()
        assertEquals(
            PatternBreakDecision.ALLOW_FIRST_VIDEO,
            pb.onShortFormFrame(ShortFormPlatform.IG_REELS, "sig_1", isVerticalScrollEvent = false, nowElapsedMs = 5_000L)
        )
        assertEquals(
            PatternBreakDecision.ALLOW_FIRST_VIDEO,
            pb.onShortFormFrame(ShortFormPlatform.IG_REELS, "sig_1", isVerticalScrollEvent = false, nowElapsedMs = 6_000L)
        )
        assertEquals(
            PatternBreakDecision.BLOCK_SWIPED_NEXT_VIDEO,
            pb.onShortFormFrame(ShortFormPlatform.IG_REELS, "sig_2", isVerticalScrollEvent = false, nowElapsedMs = 7_000L)
        )
    }

    @Test
    fun boundsCheck_and_externalRulesAsset_loadAndFilterAllPlatformsSafely() {
        val windowBounds = RectBounds(0, 0, 1080, 2400)
        // Small Home feed reel_recycler (<60% bounds) must NOT trigger Shorts block
        val inlineShelfBounds = RectBounds(0, 500, 1080, 1100)
        assertFalse(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_recycler",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = inlineShelfBounds,
                windowBounds = windowBounds
            )
        )

        // Fullscreen reel_recycler (>= 60% bounds) DOES trigger Shorts block
        val fullPlayerBounds = RectBounds(0, 100, 1080, 2200)
        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_recycler",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = fullPlayerBounds,
                windowBounds = windowBounds
            )
        )

        // Facebook Reels & Snapchat Spotlight match >= 60% player bounds
        assertTrue(
            ShortsDetectionRules.matchesFacebookReelsNode(
                viewId = "com.facebook.katana:id/fb_shorts_viewer",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = fullPlayerBounds,
                windowBounds = windowBounds
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesSnapchatSpotlightNode(
                viewId = "com.snapchat.android:id/spotlight_opera_view",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = fullPlayerBounds,
                windowBounds = windowBounds
            )
        )

        // Assets detection_rules.json loads & includes all supported browsers + seekbar noise IDs
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rules = ExternalDetectionRules.loadFromAssets(context)
        assertTrue("reel_time_bar" in rules.noisySeekbarViewIds)
        assertTrue(ShortsDetectionRules.isNoisySeekbarId("com.google.android.youtube:id/reel_time_bar", rules))
        assertTrue("org.mozilla.firefox" in rules.browserUrlBarIds)
        assertTrue("com.brave.browser" in rules.browserUrlBarIds)
        assertTrue("com.duckduckgo.mobile.android" in rules.browserUrlBarIds)

        // Hardcoded banking & emergency allowlist protects SBI & GPay unconditionally
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.google.android.apps.nbu.paisa.user", null))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.sbi.lotusintouch", null))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.sbi.SBIFreedomPlus", null))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("com.phonepe.app", null))
        assertTrue(AppCategoryClassifier.isAlwaysAllowed("net.one97.paytm", null))
    }

    @Test
    fun xTwitter_isCategorizedDistracting_protectedInMultiWindow_andMirroredInChromeWhenBlocked() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rules = ExternalDetectionRules.loadFromAssets(context)

        assertEquals(AppBucket.DISTRACTING, AppCategoryClassifier.resolveBucket("com.twitter.android", emptyMap()))
        assertEquals(AppBucket.DISTRACTING, AppCategoryClassifier.resolveBucket("com.twitter.android.lite", emptyMap()))
        assertTrue("com.twitter.android" in rules.xPackages)
        assertTrue("com.twitter.android.lite" in rules.xPackages)
        assertTrue("com.twitter.android" in rules.allDeepInspectionPackages)
        assertTrue(MultiWindowGuard.isProtectedTargetPackage("com.twitter.android"))
        assertTrue(MultiWindowGuard.isProtectedTargetPackage("com.twitter.android.lite"))

        val blockedX = setOf("com.twitter.android")
        val xDecision = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://x.com/home",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList(),
            blockedMirrorPackages = blockedX
        )
        assertTrue(xDecision is BrowserBlockDecision.Blocked)
        assertEquals(BrowserBlockReason.APP_WEB_MIRROR, (xDecision as BrowserBlockDecision.Blocked).reason)

        val twitterMobileDecision = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://mobile.twitter.com/explore",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList(),
            blockedMirrorPackages = blockedX
        )
        assertTrue(twitterMobileDecision is BrowserBlockDecision.Blocked)
        assertEquals(BrowserBlockReason.APP_WEB_MIRROR, (twitterMobileDecision as BrowserBlockDecision.Blocked).reason)

        val allowedSite = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://developer.android.com",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList(),
            blockedMirrorPackages = blockedX
        )
        assertEquals(BrowserBlockDecision.Allowed, allowedSite)
    }

    @Test
    fun webMirrorBlocking_blocksAllSocialDomainsInChrome_andBlocksSnapSpotlight() {
        val cases = listOf(
            "com.google.android.youtube" to listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://m.youtube.com", "https://youtu.be/abc"),
            "com.instagram.android" to listOf("https://www.instagram.com/explore/"),
            "com.instagram.lite" to listOf("https://instagram.com/"),
            "com.facebook.katana" to listOf("https://www.facebook.com/", "https://fb.com/watch"),
            "com.facebook.lite" to listOf("https://m.facebook.com/"),
            "com.snapchat.android" to listOf("https://www.snapchat.com/")
        )

        for ((pkg, urls) in cases) {
            for (url in urls) {
                val decision = BrowserBlockerEngine.evaluateUrl(
                    rawUrl = url,
                    blockWebShortForm = false,
                    blockWebsitesEnabled = false,
                    browserStudyModeEnabled = false,
                    adultFilterEnabled = false,
                    rules = emptyList(),
                    blockedMirrorPackages = setOf(pkg)
                )
                assertTrue("Expected $url to be blocked for $pkg", decision is BrowserBlockDecision.Blocked)
                assertEquals(BrowserBlockReason.APP_WEB_MIRROR, (decision as BrowserBlockDecision.Blocked).reason)
            }
        }

        val snapSpotlight = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAY",
            blockWebShortForm = true,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList()
        )
        assertTrue(snapSpotlight is BrowserBlockDecision.Blocked)
        assertEquals(BrowserBlockReason.WEB_SHORT_FORM, (snapSpotlight as BrowserBlockDecision.Blocked).reason)
    }

    @Test
    fun blockerEngineCoordinator_enforcesActiveScheduleBlockedPackagesJson() = runBlocking {
        val parsed = BlockerEngineCoordinator.parseBlockedPackagesJson(
            """["com.twitter.android", "com.instagram.android", " "]"""
        )
        assertEquals(setOf("com.twitter.android", "com.instagram.android"), parsed)

        val now = LocalDateTime.of(2026, 12, 8, 10, 0)
        val activeSchedule = ScheduleEntity(
            id = 901L,
            title = "Morning Deep Work",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 12 * 60,
            isEnabled = true,
            status = ScheduleStatus.ACTIVE,
            blockedPackagesJson = """["com.twitter.android","com.google.android.youtube"]"""
        )
        val inactiveSchedule = activeSchedule.copy(
            id = 902L,
            isEnabled = false,
            status = ScheduleStatus.PAUSED,
            blockedPackagesJson = """["com.snapchat.android"]"""
        )

        val resolved = BlockerEngineCoordinator.resolveActiveScheduleBlockedPackages(
            schedules = listOf(activeSchedule, inactiveSchedule),
            now = now
        )
        assertTrue("com.twitter.android" in resolved)
        assertTrue("com.google.android.youtube" in resolved)
        assertFalse("com.snapchat.android" in resolved)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        db.scheduleDao().upsert(activeSchedule)
        val coordinator = BlockerEngineCoordinator.getInstance(context)
        coordinator.ensureUnlockedRulesStarted()
        // Allow collector coroutine on Dispatchers.IO to emit updated snapshot
        var attempts = 0
        while (!coordinator.isPackageBlockedByActiveSchedule("com.twitter.android", now) && attempts < 30) {
            delay(50L)
            attempts++
        }
        assertTrue(coordinator.isPackageBlockedByActiveSchedule("com.twitter.android", now))
        assertTrue(coordinator.isPackageBlockedByFocusOrLimitOrRules("com.twitter.android", now))
        db.scheduleDao().deleteById(activeSchedule.id)
    }

    @Suppress("DEPRECATION")
    @Test
    fun browserBlocker_extractsUrlFromContentDescriptionAndToolbarEditTextFallback() {
        val rules = ExternalDetectionRules()
        val setSealedMethod = AccessibilityNodeInfo::class.java.getMethod(
            "setSealed",
            Boolean::class.javaPrimitiveType
        )
        fun seal(vararg nodes: AccessibilityNodeInfo) {
            nodes.forEach { setSealedMethod.invoke(it, true) }
        }

        // 1. url_bar with empty text but valid contentDescription
        val rootDesc = AccessibilityNodeInfo.obtain()
        val urlNode = AccessibilityNodeInfo.obtain()
        urlNode.viewIdResourceName = "com.android.chrome:id/url_bar"
        urlNode.text = ""
        urlNode.contentDescription = "https://x.com/explore"
        Shadows.shadowOf(rootDesc).addChild(urlNode)
        seal(urlNode, rootDesc)
        assertEquals(
            "https://x.com/explore",
            BrowserBlockerEngine.extractBrowserUrl(rootDesc, "com.android.chrome", rules)
        )
        rootDesc.recycle()

        // 2. Renamed url_bar ID -> toolbar EditText in top 25% of window is extracted safely
        val rootFallback = AccessibilityNodeInfo.obtain()
        rootFallback.setBoundsInScreen(Rect(0, 0, 1080, 2400))
        val midPageInput = AccessibilityNodeInfo.obtain()
        midPageInput.className = "android.widget.EditText"
        midPageInput.text = "https://example.com/ignored-mid-page"
        midPageInput.setBoundsInScreen(Rect(40, 1000, 1040, 1120))
        val toolbarInput = AccessibilityNodeInfo.obtain()
        toolbarInput.className = "android.widget.EditText"
        toolbarInput.text = "instagram.com/reels/"
        toolbarInput.setBoundsInScreen(Rect(40, 100, 1000, 220))
        Shadows.shadowOf(rootFallback).addChild(midPageInput)
        Shadows.shadowOf(rootFallback).addChild(toolbarInput)
        seal(midPageInput, toolbarInput, rootFallback)

        assertEquals(
            "instagram.com/reels/",
            BrowserBlockerEngine.extractBrowserUrl(rootFallback, "com.android.chrome", rules)
        )
        rootFallback.recycle()
    }

    @Test
    fun youtubeStudyMode_softBackRoutesToBackAndPause_onlyFallsBackToHomeWhenStuck_andStrictModeUnchanged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tracker = StudyModeSoftBackTracker(maxBackAttemptsBeforeHome = 2, resetWindowMs = 10_000L)
        val surfaceKey = YouTubeStudyModeEngine.surfaceKeyFor(
            ShortsDetectionRules.YOUTUBE_PACKAGE,
            YouTubeStudyDecision.BlockedNonStudyChannel("Random Vlogs")
        )

        var pauseCount = 0
        var backCount = 0
        var homeCount = 0
        var resetCount = 0

        val execAction: (StudyModeExitAction, Boolean) -> StudyModeExitAction = { planned, pauseMedia ->
            BlockOverlayController.performSoftBackOrHome(
                context = context,
                action = planned,
                pauseMedia = pauseMedia,
                performPause = { pauseCount++ },
                performBack = {
                    backCount++
                    true
                },
                performHome = { homeCount++ }
            )
        }

        // Attempt 1 & 2 on the same blocked surface step back inside YouTube + pause media
        val first = AppBlockerInterceptor.executeStudyModeSoftBack(
            context = context,
            surfaceKey = surfaceKey,
            pauseMedia = true,
            nowElapsedMs = 1_000L,
            tracker = tracker,
            resetStudySession = { resetCount++ },
            dispatchAction = execAction
        )
        assertEquals(StudyModeExitAction.BACK_AND_PAUSE, first)
        assertEquals(1, pauseCount)
        assertEquals(1, backCount)
        assertEquals(0, homeCount)
        assertEquals(1, resetCount)
        assertTrue(tracker.isInGraceWindow(surfaceKey, 1_200L))
        assertFalse(tracker.isInGraceWindow(surfaceKey, 1_700L))

        val second = AppBlockerInterceptor.executeStudyModeSoftBack(
            context = context,
            surfaceKey = surfaceKey,
            pauseMedia = true,
            nowElapsedMs = 2_000L,
            tracker = tracker,
            resetStudySession = { resetCount++ },
            dispatchAction = execAction
        )
        assertEquals(StudyModeExitAction.BACK_AND_PAUSE, second)
        assertEquals(2, pauseCount)
        assertEquals(2, backCount)
        assertEquals(0, homeCount)

        // Attempt 3 still stuck on same blocked surface falls back to HOME
        val third = AppBlockerInterceptor.executeStudyModeSoftBack(
            context = context,
            surfaceKey = surfaceKey,
            pauseMedia = true,
            nowElapsedMs = 3_000L,
            tracker = tracker,
            resetStudySession = { resetCount++ },
            dispatchAction = execAction
        )
        assertEquals(StudyModeExitAction.FALLBACK_HOME, third)
        assertEquals(2, pauseCount)
        assertEquals(2, backCount)
        assertEquals(1, homeCount)

        // Different blocked surface starts fresh with BACK_AND_PAUSE
        val otherSurface = YouTubeStudyModeEngine.surfaceKeyFor(
            ShortsDetectionRules.YOUTUBE_PACKAGE,
            YouTubeStudyDecision.BlockedNonStudyChannel("Gaming Live")
        )
        val fresh = AppBlockerInterceptor.executeStudyModeSoftBack(
            context = context,
            surfaceKey = otherSurface,
            pauseMedia = true,
            nowElapsedMs = 3_500L,
            tracker = tracker,
            resetStudySession = { resetCount++ },
            dispatchAction = execAction
        )
        assertEquals(StudyModeExitAction.BACK_AND_PAUSE, fresh)
        assertEquals(3, backCount)
        assertEquals(1, homeCount)

        // Failed performBack() safely falls back to HOME
        val fallbackOnNoService = BlockOverlayController.performSoftBackOrHome(
            context = context,
            action = StudyModeExitAction.BACK_AND_PAUSE,
            pauseMedia = true,
            performPause = { pauseCount++ },
            performBack = { false },
            performHome = { homeCount++ }
        )
        assertEquals(StudyModeExitAction.FALLBACK_HOME, fallbackOnNoService)
        assertEquals(2, homeCount)

        // Strict Mode / whole-app hard blocks default to softBackExit = false (Home ejection unchanged)
        val strictPayload = BlockOverlayPayload.CalmHardBlock(
            packageName = ShortsDetectionRules.YOUTUBE_PACKAGE,
            appName = "YouTube",
            isFocusModeBlock = true
        )
        assertFalse(strictPayload.softBackExit)

        var softBackInvoked = false
        var strictHomeInvoked = false
        val controller = BlockOverlayController(
            context = context,
            onStayInFocus = { strictHomeInvoked = true },
            onContinueMindfulPass = {},
            onOpenYouTubeStudySettings = {},
            onSoftBackExit = { softBackInvoked = true }
        )
        val studyPayload = strictPayload.copy(
            softBackExit = true,
            softBackSurfaceKey = surfaceKey,
            stayActionLabel = "Go Back"
        )
        // Strict hard block vs soft-back Study Mode payload routing
        assertTrue(studyPayload.softBackExit)
        assertFalse(controller.isShowingHardBlockForPackage(ShortsDetectionRules.YOUTUBE_PACKAGE))

        controller.dispatchExitForPayload(studyPayload)
        assertTrue(softBackInvoked)
        assertFalse(strictHomeInvoked)

        softBackInvoked = false
        controller.dispatchExitForPayload(strictPayload)
        assertFalse(softBackInvoked)
        assertTrue(strictHomeInvoked)
    }
}
