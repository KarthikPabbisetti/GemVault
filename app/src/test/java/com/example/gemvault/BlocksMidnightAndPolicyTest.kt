package com.example.gemvault

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.gemvault.blocker.BrowserBlockDecision
import com.example.gemvault.blocker.BrowserBlockReason
import com.example.gemvault.blocker.BrowserBlockerEngine
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.DailyLimitResetHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId

class BlocksMidnightAndPolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun calendarDayMidnightReset_resetsStrictlyAtMidnight_notRolling24Hours() {
        val zone = ZoneId.of("Asia/Kolkata")
        val dayOne = LocalDate.of(2026, 12, 9)
        val dayTwo = LocalDate.of(2026, 12, 10)
        val nextMidnightMs = DailyLimitResetHelper.nextMidnightEpochMs(dayOne, zone)
        val oneMinBeforeMidnight = nextMidnightMs - 60_000L

        val limit = AppLimitEntity(
            packageName = "com.google.android.youtube",
            dailyBudgetMs = 40 * 60_000L,
            isEnabled = true,
            mindfulPauseEnabled = true,
            pauseDurationSec = 4,
            strictLockedUntilMs = nextMidnightMs,
            emergencyMinutesUsedToday = 10,
            lastResetDayKey = dayOne.toString()
        )

        // Same calendar day before midnight: preserves emergency bonus and strict lock
        val sameDay = DailyLimitResetHelper.reconcileAppLimit(limit, dayOne, oneMinBeforeMidnight)
        assertEquals(10, sameDay.emergencyMinutesUsedToday)
        assertEquals(nextMidnightMs, sameDay.strictLockedUntilMs)
        assertEquals(50 * 60_000L, DailyLimitResetHelper.effectiveDailyBudgetMs(sameDay, dayOne))

        // Next calendar day (even 1 minute after midnight): resets counters & lock immediately
        val afterMidnight = DailyLimitResetHelper.reconcileAppLimit(limit, dayTwo, nextMidnightMs + 60_000L)
        assertEquals(0, afterMidnight.emergencyMinutesUsedToday)
        assertEquals(0L, afterMidnight.strictLockedUntilMs)
        assertEquals(dayTwo.toString(), afterMidnight.lastResetDayKey)
        assertEquals(40 * 60_000L, DailyLimitResetHelper.effectiveDailyBudgetMs(afterMidnight, dayTwo))

        // Short-form rule also resets on new calendar day
        val shortRule = ShortFormRuleEntity(
            platformKey = ShortFormPlatform.YT_SHORTS,
            isEnabled = true,
            blockMode = ShortFormBlockMode.STRICT_BLOCK,
            dailyLimitMs = 0L,
            usedTodayMs = 900_000L,
            lastResetDayKey = dayOne.toString()
        )
        val resetShortRule = DailyLimitResetHelper.reconcileShortFormRule(shortRule, dayTwo)
        assertEquals(0L, resetShortRule.usedTodayMs)
        assertEquals(dayTwo.toString(), resetShortRule.lastResetDayKey)
    }

    @Test
    fun appLimitPolicy_boundsEmergencyUses0To5_andResetsOnNewCalendarDay() = runTest {
        val file = tempFolder.newFile("policy_prefs.preferences_pb")
        val repo = UserPreferencesRepository(PreferenceDataStoreFactory.create(produceFile = { file }))

        val policy = AppLimitPolicy(
            packageName = "org.lichess.mobileapp",
            maxEmergencyUses = 9, // should clamp to 5
            emergencyUsesUsedToday = 0,
            showRemindersBeforeLimit = false,
            strictMode = false,
            lastResetDayKey = "2026-12-09"
        )
        repo.upsertAppLimitPolicy(policy)

        val stored = repo.userPreferences.first().appLimitPolicies["org.lichess.mobileapp"]!!
        assertEquals(5, stored.maxEmergencyUses)
        assertFalse(stored.showRemindersBeforeLimit)
        assertEquals(5, stored.emergencyUsesRemaining("2026-12-09"))

        assertTrue(repo.consumeEmergencyUse("org.lichess.mobileapp", "2026-12-09"))
        assertEquals(4, repo.userPreferences.first().appLimitPolicies["org.lichess.mobileapp"]!!.emergencyUsesRemaining("2026-12-09"))

        // Crossing midnight resets emergencyUsesUsedToday back to 0 -> 5 remaining again
        repo.resetAppLimitPoliciesForDayIfNeeded("2026-12-10")
        val nextDayPolicy = repo.userPreferences.first().appLimitPolicies["org.lichess.mobileapp"]!!
        assertEquals(0, nextDayPolicy.emergencyUsesUsedToday)
        assertEquals(5, nextDayPolicy.emergencyUsesRemaining("2026-12-10"))

        // Strict mode disables emergency bypasses regardless of maxEmergencyUses
        val strictPolicy = nextDayPolicy.copy(strictMode = true)
        assertEquals(0, strictPolicy.emergencyUsesRemaining("2026-12-10"))
        assertFalse(strictPolicy.canUseEmergencyPass("2026-12-10"))
    }

    @Test
    fun browserBlocker_blocksKeywordsAndDistractingSites_whilePreservingGemini() {
        val rules = listOf(
            WebsiteRuleEntity(pattern = "gambling", ruleType = WebsiteRuleType.BLOCK),
            WebsiteRuleEntity(pattern = "reddit.com", ruleType = WebsiteRuleType.BLOCK)
        )

        val gamblingBlocked = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://best-gambling-odds.example/live",
            blockWebShortForm = false,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = rules
        )
        assertTrue(gamblingBlocked is BrowserBlockDecision.Blocked)
        assertEquals(
            BrowserBlockReason.CUSTOM_BLOCKED_SITE,
            (gamblingBlocked as BrowserBlockDecision.Blocked).reason
        )

        val geminiAllowedInStudy = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://gemini.google.com/app",
            blockWebShortForm = true,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = true,
            adultFilterEnabled = true,
            rules = rules
        )
        assertEquals(BrowserBlockDecision.Allowed, geminiAllowedInStudy)

        val aiStudioAllowed = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://aistudio.google.com/prompts/new",
            blockWebShortForm = true,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = true,
            adultFilterEnabled = true,
            rules = rules
        )
        assertEquals(BrowserBlockDecision.Allowed, aiStudioAllowed)
    }

    @Test
    fun essentialAndBankingApps_areAlwaysProtectedFromLockouts() {
        val criticalAndBanking = listOf(
            "com.example.gemvault",
            "com.android.systemui",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.server.telecom",
            "com.android.incallui",
            "com.android.emergency",
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "com.sbi.lotusintouch",
            "com.sbi.SBIFreedomPlus",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "com.dreamplug.androidapp",
            "com.snapwork.hdfc",
            "com.axis.mobile"
        )
        for (pkg in criticalAndBanking) {
            assertTrue("Expected $pkg to be always allowed", AppCategoryClassifier.isAlwaysAllowed(pkg, null))
        }
        assertFalse(AppCategoryClassifier.isAlwaysAllowed("com.google.android.youtube", null))
        assertFalse(AppCategoryClassifier.isAlwaysAllowed("com.instagram.android", null))
    }
}
