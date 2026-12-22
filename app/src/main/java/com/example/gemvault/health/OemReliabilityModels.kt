package com.example.gemvault.health

enum class OemFamily {
    XIAOMI_HYPEROS_MIUI,
    SAMSUNG_ONEUI,
    OPPO_REALME_ONEPLUS,
    VIVO_IQOO,
    MOTOROLA,
    GENERIC_ANDROID
}

enum class OemStepPriority {
    CRITICAL,
    RECOMMENDED
}

enum class OemDeepLinkTarget {
    XIAOMI_AUTOSTART,
    XIAOMI_BATTERY_SAVER,
    XIAOMI_BACKGROUND_POPUP,
    SAMSUNG_BATTERY_LIMITS,
    OPPO_REALME_ONEPLUS_AUTOSTART,
    OPPO_REALME_ONEPLUS_BATTERY,
    VIVO_IQOO_AUTOSTART,
    VIVO_IQOO_HIGH_BACKGROUND_POWER,
    ANDROID_IGNORE_BATTERY_OPTIMIZATIONS,
    ANDROID_EXACT_ALARM_SETTINGS,
    ANDROID_APP_DETAILS,
    ANDROID_ACCESSIBILITY_SETTINGS,
    MANUAL_RECENTS_LOCK
}

data class OemGuidedStep(
    val id: String,
    val title: String,
    val summary: String,
    val manualPathHint: String,
    val priority: OemStepPriority,
    val target: OemDeepLinkTarget,
    val requiresManualConfirmation: Boolean
)

data class OemReliabilityProfile(
    val family: OemFamily,
    val displayName: String,
    val shortKillRiskNote: String,
    val steps: List<OemGuidedStep>
)
