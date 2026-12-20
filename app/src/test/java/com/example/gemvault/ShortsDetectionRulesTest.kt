package com.example.gemvault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsDetectionRulesTest {

    @Test
    fun youtubeNormalVideoWithShortAndRemixInTitle_isNotBlocked() {
        assertFalse(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/video_info_view",
                contentDesc = "A short history of jazz (Remix) - 4 minutes, 12 seconds - 1.5M views",
                text = "",
                isSelected = false
            )
        )
    }

    @Test
    fun youtubeHomeShortsShelfAndCreateMenu_areNotBlocked() {
        assertFalse(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_recycler",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
        assertFalse(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_item_container",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
        assertFalse(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "",
                contentDesc = "Create a Short",
                text = "Create a Short",
                isSelected = false
            )
        )
    }

    @Test
    fun youtubeShortsPlayerAndSelectedTab_areBlocked() {
        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "",
                contentDesc = "Shorts",
                text = "Shorts",
                isSelected = true
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_watch_fragment_root",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/shorts_player_overlay",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "",
                contentDesc = "Like this short",
                text = "",
                isSelected = false
            )
        )
    }

    @Test
    fun instagramStories_areNotBlockedByReelsRules() {
        assertFalse(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/reel_viewer_root",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
    }

    @Test
    fun instagramReelsViewerAndSelectedTab_areBlocked() {
        assertTrue(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "",
                contentDesc = "Reels",
                text = "Reels",
                isSelected = true
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/clips_viewer_view_pager",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
        assertTrue(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/clips_video_container",
                contentDesc = "",
                text = "",
                isSelected = false
            )
        )
    }

    @Test
    fun shortsReelsSpotlight_045fBoundsThreshold_allowsVisibleBarsWhileRejectingInlineShelves() {
        val windowBounds = RectBounds(0, 0, 1080, 2400)
        // 50% coverage (e.g. player with visible top/bottom bars) -> >= 0.45f -> blocked
        val playerWithBarsBounds = RectBounds(0, 300, 1080, 1500)
        // 25% coverage (inline Home feed shelf) -> < 0.45f -> NOT blocked
        val inlineShelfBounds = RectBounds(0, 500, 1080, 1100)

        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "com.google.android.youtube:id/reel_recycler",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = playerWithBarsBounds,
                windowBounds = windowBounds
            )
        )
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

        assertTrue(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/clips_media_component",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = playerWithBarsBounds,
                windowBounds = windowBounds
            )
        )
        assertFalse(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/clips_media_component",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = inlineShelfBounds,
                windowBounds = windowBounds
            )
        )

        // Instagram Stories must stay unblocked even if covering >= 45%
        assertFalse(
            ShortsDetectionRules.matchesReelsNode(
                viewId = "com.instagram.android:id/reel_viewer_root",
                contentDesc = "",
                text = "",
                isSelected = false,
                nodeBounds = playerWithBarsBounds,
                windowBounds = windowBounds
            )
        )

        assertTrue(
            ShortsDetectionRules.matchesShortsNode(
                viewId = "",
                contentDesc = "Comment on this short",
                text = "",
                isSelected = false
            )
        )
    }
}
