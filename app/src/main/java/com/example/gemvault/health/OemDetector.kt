package com.example.gemvault.health

import android.os.Build
import java.util.Locale

/**
 * Pure-Kotlin OEM family detector and guided anti-kill reliability profile catalog.
 */
object OemDetector {

    fun detectFamily(
        manufacturer: String?,
        brand: String?,
        miuiVersionName: String? = null,
        hyperOsVersionName: String? = null
    ): OemFamily {
        if (!miuiVersionName.isNullOrBlank() || !hyperOsVersionName.isNullOrBlank()) {
            return OemFamily.XIAOMI_HYPEROS_MIUI
        }
        val m = manufacturer?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val b = brand?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val combined = listOf(m, b)

        return when {
            combined.any { it.contains("xiaomi") || it.contains("redmi") || it.contains("poco") } ->
                OemFamily.XIAOMI_HYPEROS_MIUI
            combined.any { it.contains("samsung") } ->
                OemFamily.SAMSUNG_ONEUI
            combined.any { it.contains("oppo") || it.contains("realme") || it.contains("oneplus") } ->
                OemFamily.OPPO_REALME_ONEPLUS
            combined.any { it.contains("vivo") || it.contains("iqoo") } ->
                OemFamily.VIVO_IQOO
            combined.any { it.contains("motorola") || it.contains("moto") } ->
                OemFamily.MOTOROLA
            else ->
                OemFamily.GENERIC_ANDROID
        }
    }

    fun detectProfile(
        manufacturer: String?,
        brand: String?,
        miuiVersionName: String? = null,
        hyperOsVersionName: String? = null
    ): OemReliabilityProfile = profileForFamily(
        detectFamily(
            manufacturer = manufacturer,
            brand = brand,
            miuiVersionName = miuiVersionName,
            hyperOsVersionName = hyperOsVersionName
        )
    )

    fun profileForFamily(family: OemFamily): OemReliabilityProfile = when (family) {
        OemFamily.XIAOMI_HYPEROS_MIUI -> OemReliabilityProfile(
            family = OemFamily.XIAOMI_HYPEROS_MIUI,
            displayName = "Xiaomi / Redmi / POCO (HyperOS / MIUI)",
            shortKillRiskNote = "HyperOS/MIUI aggressively kills background services and blocks background overlays unless Autostart, Battery Saver, and Background Pop-up are enabled.",
            steps = listOf(
                OemGuidedStep(
                    id = "xiaomi_autostart",
                    title = "Enable Autostart",
                    summary = "Allow GemVault to launch and recover protection automatically in the background.",
                    manualPathHint = "Settings → Apps → Manage apps → GemVault → Autostart",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.XIAOMI_AUTOSTART,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "xiaomi_battery_no_restrictions",
                    title = "Battery Saver: No restrictions",
                    summary = "Prevent MIUI/HyperOS from throttling or killing Accessibility and active Focus timers.",
                    manualPathHint = "App Info → Battery saver → No restrictions",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.XIAOMI_BATTERY_SAVER,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "xiaomi_bg_popup",
                    title = "Allow background pop-up windows",
                    summary = "Let GemVault display block overlays reliably over Shorts, Reels, and browsers.",
                    manualPathHint = "App Info → Other permissions → Display pop-up windows while running in the background",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.XIAOMI_BACKGROUND_POPUP,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "xiaomi_recents_lock",
                    title = "Lock GemVault in Recents",
                    summary = "Pin GemVault in the Recent Apps switcher so swipe-clear does not stop protection.",
                    manualPathHint = "Swipe up to Recents → long-press GemVault card → tap padlock icon",
                    priority = OemStepPriority.RECOMMENDED,
                    target = OemDeepLinkTarget.MANUAL_RECENTS_LOCK,
                    requiresManualConfirmation = true
                )
            )
        )

        OemFamily.SAMSUNG_ONEUI -> OemReliabilityProfile(
            family = OemFamily.SAMSUNG_ONEUI,
            displayName = "Samsung One UI",
            shortKillRiskNote = "One UI puts apps into deep sleep unless set to Unrestricted and added to Never auto sleeping apps.",
            steps = listOf(
                OemGuidedStep(
                    id = "samsung_battery_unrestricted",
                    title = "Unrestricted & Never Auto Sleeping",
                    summary = "Set GemVault battery to Unrestricted and add it to Never auto sleeping apps.",
                    manualPathHint = "Settings → Battery → Background usage limits → Never auto sleeping apps",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.SAMSUNG_BATTERY_LIMITS,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "samsung_pause_unused",
                    title = "Disable pause app activity if unused",
                    summary = "Prevent Android/One UI from hibernating GemVault permissions after inactivity.",
                    manualPathHint = "App Info → Remove permissions / Pause app activity if unused → Off",
                    priority = OemStepPriority.RECOMMENDED,
                    target = OemDeepLinkTarget.ANDROID_APP_DETAILS,
                    requiresManualConfirmation = true
                )
            )
        )

        OemFamily.OPPO_REALME_ONEPLUS -> OemReliabilityProfile(
            family = OemFamily.OPPO_REALME_ONEPLUS,
            displayName = "Oppo / Realme / OnePlus (ColorOS / OxygenOS)",
            shortKillRiskNote = "ColorOS/OxygenOS freezes background apps unless Auto-launch and background activity are explicitly allowed.",
            steps = listOf(
                OemGuidedStep(
                    id = "oplus_autostart",
                    title = "Allow Auto-launch & Background Activity",
                    summary = "Enable foreground/background activity and auto-launch so schedules and blocking stay alive.",
                    manualPathHint = "App Info → Battery usage → Allow foreground & background activity + Allow auto-launch",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.OPPO_REALME_ONEPLUS_AUTOSTART,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "oplus_battery",
                    title = "Disable Battery Optimization & Freeze",
                    summary = "Exempt GemVault from background freeze and aggressive power management.",
                    manualPathHint = "Settings → Battery → App battery management → GemVault → Don't optimize / Allow background",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.OPPO_REALME_ONEPLUS_BATTERY,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "oplus_recents_lock",
                    title = "Lock GemVault in Recents",
                    summary = "Pin GemVault in the Recent Apps switcher to protect background monitoring.",
                    manualPathHint = "Open Recent Apps → tap GemVault menu → Lock",
                    priority = OemStepPriority.RECOMMENDED,
                    target = OemDeepLinkTarget.MANUAL_RECENTS_LOCK,
                    requiresManualConfirmation = true
                )
            )
        )

        OemFamily.VIVO_IQOO -> OemReliabilityProfile(
            family = OemFamily.VIVO_IQOO,
            displayName = "Vivo / iQOO (FuntouchOS / OriginOS)",
            shortKillRiskNote = "FuntouchOS/OriginOS stops background accessibility services unless Autostart and High background power consumption are allowed.",
            steps = listOf(
                OemGuidedStep(
                    id = "vivo_autostart",
                    title = "Enable Autostart",
                    summary = "Allow GemVault to auto-start and maintain protection in iManager / App Manager.",
                    manualPathHint = "iManager / Settings → Apps → Autostart → GemVault",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.VIVO_IQOO_AUTOSTART,
                    requiresManualConfirmation = true
                ),
                OemGuidedStep(
                    id = "vivo_high_bg_power",
                    title = "Allow High Background Power",
                    summary = "Prevent Vivo's power manager from terminating GemVault during Focus sessions.",
                    manualPathHint = "Settings → Battery → Background power consumption management → GemVault → Unrestricted",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.VIVO_IQOO_HIGH_BACKGROUND_POWER,
                    requiresManualConfirmation = true
                )
            )
        )

        OemFamily.MOTOROLA -> OemReliabilityProfile(
            family = OemFamily.MOTOROLA,
            displayName = "Motorola (MyUX / Hello UI)",
            shortKillRiskNote = "MyUX/Adaptive Battery may sleep background apps during long Focus sessions unless set to Unrestricted.",
            steps = listOf(
                OemGuidedStep(
                    id = "moto_battery_unrestricted",
                    title = "Set App Battery Usage to Unrestricted",
                    summary = "Tap the Allow background usage row and select Unrestricted for reliable timers & blocking.",
                    manualPathHint = "App Info → App battery usage → Allow background usage → Unrestricted",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.ANDROID_IGNORE_BATTERY_OPTIMIZATIONS,
                    requiresManualConfirmation = false
                ),
                OemGuidedStep(
                    id = "moto_adaptive_battery",
                    title = "Disable pause app activity if unused",
                    summary = "Keep GemVault permissions active even when you don't open the app daily.",
                    manualPathHint = "App Info → Pause app activity if unused → Off",
                    priority = OemStepPriority.RECOMMENDED,
                    target = OemDeepLinkTarget.ANDROID_APP_DETAILS,
                    requiresManualConfirmation = true
                )
            )
        )

        OemFamily.GENERIC_ANDROID -> OemReliabilityProfile(
            family = OemFamily.GENERIC_ANDROID,
            displayName = "Android Background Reliability",
            shortKillRiskNote = "Doze and unused-app hibernation can interrupt background focus timers and accessibility monitoring.",
            steps = listOf(
                OemGuidedStep(
                    id = "generic_battery_unrestricted",
                    title = "Set App Battery Usage to Unrestricted",
                    summary = "Allow GemVault to run unrestricted in the background without Doze interruptions.",
                    manualPathHint = "App Info → App battery usage → Unrestricted",
                    priority = OemStepPriority.CRITICAL,
                    target = OemDeepLinkTarget.ANDROID_IGNORE_BATTERY_OPTIMIZATIONS,
                    requiresManualConfirmation = false
                ),
                OemGuidedStep(
                    id = "generic_unused_pause",
                    title = "Disable pause app activity if unused",
                    summary = "Prevent Android from hibernating GemVault permissions after inactivity.",
                    manualPathHint = "App Info → Pause app activity if unused → Off",
                    priority = OemStepPriority.RECOMMENDED,
                    target = OemDeepLinkTarget.ANDROID_APP_DETAILS,
                    requiresManualConfirmation = true
                )
            )
        )
    }

    fun detectCurrentDeviceProfile(): OemReliabilityProfile {
        val miuiVersion = readSystemProperty("ro.miui.ui.version.name")
        val hyperOsVersion = readSystemProperty("ro.mi.os.version.name")
        return detectProfile(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            miuiVersionName = miuiVersion,
            hyperOsVersionName = hyperOsVersion
        )
    }

    private fun readSystemProperty(key: String): String? = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val method = cls.getMethod("get", String::class.java)
        (method.invoke(null, key) as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
