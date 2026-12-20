package com.example.gemvault.data.local.model

enum class FocusMode {
    TIMER,
    STOPWATCH,
    POMODORO
}

enum class FocusSessionStatus {
    RUNNING,
    COMPLETED,
    ABANDONED
}

enum class ScheduleType {
    RECURRING,
    ONE_TIME,
    NIGHT_MODE
}

enum class ScheduleStatus {
    SCHEDULED,
    ACTIVE,
    PAUSED,
    ENDED
}

enum class AppBucket {
    PRODUCTIVE,
    DISTRACTING,
    OTHERS
}

enum class ShortFormPlatform(val displayName: String, val targetPackage: String) {
    YT_SHORTS("YouTube Shorts", "com.google.android.youtube"),
    IG_REELS("Instagram Reels", "com.instagram.android"),
    FB_REELS("Facebook Reels", "com.facebook.katana"),
    SNAP_SPOTLIGHT("Snapchat Spotlight", "com.snapchat.android")
}

enum class ShortFormBlockMode {
    STRICT_BLOCK,
    PATTERN_BREAK
}

enum class WebsiteRuleType {
    BLOCK,
    STUDY_WHITELIST,
    ADULT_FILTER
}
