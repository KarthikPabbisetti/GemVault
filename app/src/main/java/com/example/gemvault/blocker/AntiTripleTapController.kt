package com.example.gemvault.blocker

import com.example.gemvault.data.local.model.ShortFormPlatform

enum class AntiTripleTapPhase {
    IDLE,
    VERIFYING_BACK_1,
    VERIFYING_BACK_2,
    ESCALATED_SHIELD
}

enum class EscalationAction {
    DO_NOTHING,
    DISPATCH_BACK_AND_SCHEDULE_CHECK,
    ESCALATE_SHIELD_AND_HOME
}

data class EscalationDecision(
    val action: EscalationAction,
    val verificationDelayMs: Long = AntiTripleTapStateMachine.VERIFY_DELAY_MS,
    val shieldDurationMs: Long = AntiTripleTapStateMachine.SHIELD_DURATION_MS
)

/**
 * Replaces static blind cooldowns with an active verification state machine:
 * - First Shorts/Reels hit: dispatch `GLOBAL_ACTION_BACK` and schedule a 350ms check.
 * - Check #1 still in Shorts/Reels: dispatch Back again and schedule a 2nd 350ms check.
 * - Check #2 still in Shorts/Reels (rapid re-tap bypass): escalate to a 2s opaque overlay
 *   shield + `GLOBAL_ACTION_HOME`.
 */
class AntiTripleTapStateMachine {

    private data class PlatformState(
        var phase: AntiTripleTapPhase = AntiTripleTapPhase.IDLE,
        var verificationDueAtMs: Long = 0L,
        var shieldUntilMs: Long = 0L
    )

    private val states = mutableMapOf<ShortFormPlatform, PlatformState>()

    private fun stateFor(platform: ShortFormPlatform): PlatformState =
        states.getOrPut(platform) { PlatformState() }

    fun currentPhase(platform: ShortFormPlatform): AntiTripleTapPhase =
        stateFor(platform).phase

    fun isAwaitingVerificationOrActiveShield(
        platform: ShortFormPlatform,
        nowElapsedMs: Long
    ): Boolean {
        val st = states[platform] ?: return false
        return when (st.phase) {
            AntiTripleTapPhase.IDLE -> false
            AntiTripleTapPhase.VERIFYING_BACK_1,
            AntiTripleTapPhase.VERIFYING_BACK_2 -> true
            AntiTripleTapPhase.ESCALATED_SHIELD -> nowElapsedMs < st.shieldUntilMs
        }
    }

    fun onShortsDetected(
        platform: ShortFormPlatform,
        nowElapsedMs: Long
    ): EscalationDecision {
        val st = stateFor(platform)
        when (st.phase) {
            AntiTripleTapPhase.ESCALATED_SHIELD -> {
                if (nowElapsedMs < st.shieldUntilMs) {
                    return EscalationDecision(EscalationAction.DO_NOTHING)
                }
                st.phase = AntiTripleTapPhase.IDLE
                st.shieldUntilMs = 0L
            }
            AntiTripleTapPhase.VERIFYING_BACK_1,
            AntiTripleTapPhase.VERIFYING_BACK_2 -> {
                if (st.verificationDueAtMs > 0L && nowElapsedMs >= st.verificationDueAtMs + VERIFY_DELAY_MS) {
                    st.phase = AntiTripleTapPhase.IDLE
                    st.verificationDueAtMs = 0L
                } else {
                    // Already awaiting scheduled 350ms verification check.
                    return EscalationDecision(EscalationAction.DO_NOTHING)
                }
            }
            AntiTripleTapPhase.IDLE -> Unit
        }

        st.phase = AntiTripleTapPhase.VERIFYING_BACK_1
        st.verificationDueAtMs = nowElapsedMs + VERIFY_DELAY_MS
        return EscalationDecision(
            action = EscalationAction.DISPATCH_BACK_AND_SCHEDULE_CHECK,
            verificationDelayMs = VERIFY_DELAY_MS
        )
    }

    fun onVerificationCheck(
        platform: ShortFormPlatform,
        stillDetected: Boolean,
        nowElapsedMs: Long
    ): EscalationDecision {
        val st = stateFor(platform)
        if (!stillDetected) {
            st.phase = AntiTripleTapPhase.IDLE
            st.verificationDueAtMs = 0L
            return EscalationDecision(EscalationAction.DO_NOTHING)
        }

        return when (st.phase) {
            AntiTripleTapPhase.VERIFYING_BACK_1 -> {
                st.phase = AntiTripleTapPhase.VERIFYING_BACK_2
                st.verificationDueAtMs = nowElapsedMs + VERIFY_DELAY_MS
                EscalationDecision(
                    action = EscalationAction.DISPATCH_BACK_AND_SCHEDULE_CHECK,
                    verificationDelayMs = VERIFY_DELAY_MS
                )
            }
            AntiTripleTapPhase.VERIFYING_BACK_2 -> {
                st.phase = AntiTripleTapPhase.ESCALATED_SHIELD
                st.verificationDueAtMs = 0L
                st.shieldUntilMs = nowElapsedMs + SHIELD_DURATION_MS
                EscalationDecision(
                    action = EscalationAction.ESCALATE_SHIELD_AND_HOME,
                    shieldDurationMs = SHIELD_DURATION_MS
                )
            }
            AntiTripleTapPhase.IDLE,
            AntiTripleTapPhase.ESCALATED_SHIELD -> {
                EscalationDecision(EscalationAction.DO_NOTHING)
            }
        }
    }

    fun reset(platform: ShortFormPlatform? = null) {
        if (platform == null) {
            states.clear()
        } else {
            states.remove(platform)
        }
    }

    companion object {
        const val VERIFY_DELAY_MS = 350L
        const val SHIELD_DURATION_MS = 2_000L
    }
}

enum class PatternBreakDecision {
    ALLOW_FIRST_VIDEO,
    BLOCK_SWIPED_NEXT_VIDEO
}

/**
 * Pattern-Break tracker: allows opening a single Short/Reel intentionally, then triggers Back
 * and a Pattern-Break prompt as soon as a vertical swipe or caption/video signature change
 * indicates doom-scrolling to the next item.
 */
class PatternBreakTracker {

    private data class SessionRecord(
        var firstSignature: String,
        var lastSeenElapsedMs: Long
    )

    private val sessions = mutableMapOf<ShortFormPlatform, SessionRecord>()

    @Synchronized
    fun onShortFormFrame(
        platform: ShortFormPlatform,
        signature: String,
        isVerticalScrollEvent: Boolean,
        nowElapsedMs: Long
    ): PatternBreakDecision {
        val existing = sessions[platform]
        val normalizedSig = signature.trim()

        if (existing == null || (nowElapsedMs - existing.lastSeenElapsedMs) > SESSION_EXPIRY_MS) {
            sessions[platform] = SessionRecord(
                firstSignature = normalizedSig,
                lastSeenElapsedMs = nowElapsedMs
            )
            return PatternBreakDecision.ALLOW_FIRST_VIDEO
        }

        existing.lastSeenElapsedMs = nowElapsedMs
        if (existing.firstSignature.isEmpty() && normalizedSig.isNotEmpty()) {
            existing.firstSignature = normalizedSig
        }

        if (isVerticalScrollEvent) {
            return PatternBreakDecision.BLOCK_SWIPED_NEXT_VIDEO
        }

        if (normalizedSig.isNotEmpty() &&
            existing.firstSignature.isNotEmpty() &&
            normalizedSig != existing.firstSignature
        ) {
            return PatternBreakDecision.BLOCK_SWIPED_NEXT_VIDEO
        }

        return PatternBreakDecision.ALLOW_FIRST_VIDEO
    }

    @Synchronized
    fun resetIfSustainedNonMatch(
        platform: ShortFormPlatform,
        nowElapsedMs: Long,
        sustainedMs: Long = SUSTAINED_NON_SHORTS_RESET_MS
    ) {
        val existing = sessions[platform] ?: return
        if ((nowElapsedMs - existing.lastSeenElapsedMs) > sustainedMs) {
            sessions.remove(platform)
        }
    }

    @Synchronized
    fun reset(platform: ShortFormPlatform? = null) {
        if (platform == null) {
            sessions.clear()
        } else {
            sessions.remove(platform)
        }
    }

    companion object {
        const val SESSION_EXPIRY_MS = 60_000L
        const val SUSTAINED_NON_SHORTS_RESET_MS = 2_500L
    }
}
