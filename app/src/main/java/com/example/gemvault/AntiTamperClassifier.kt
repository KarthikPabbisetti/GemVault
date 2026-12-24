package com.example.gemvault

import java.util.Locale

enum class TamperMatchKind {
    NONE,
    SETTINGS_APP_INFO,
    DEVICE_ADMIN_DEACTIVATION,
    PACKAGE_INSTALLER_UNINSTALL
}

data class TamperWindowSnapshot(
    val packageName: String,
    val className: String = "",
    val texts: List<String> = emptyList(),
    val viewIds: List<String> = emptyList(),
    val isFloatingOrDialog: Boolean = false,
    val isAccessibilityOverlay: Boolean = false
)

data class AntiTamperDecision(
    val shouldBlock: Boolean,
    val matchKind: TamperMatchKind = TamperMatchKind.NONE,
    val preferDialogDismiss: Boolean = false,
    val shouldClickCancel: Boolean = false,
    val matchedPackage: String = ""
)

/**
 * Pure, JVM-testable anti-tamper classifier inspecting interactive window snapshots
 * (package name, class name, viewIds, and collected texts).
 *
 * Strictly scoped to GemVault ("gemvault" or "com.example.gemvault"):
 * - Never matches GemVault's own package (`com.example.gemvault`) or `TYPE_ACCESSIBILITY_OVERLAY`
 *   windows so the shield overlay can never match itself.
 * - Never blocks other apps' App info or uninstall prompts.
 * - Normalizes `&` to `and` so OEM variants like Motorola Hello UI's `"Deactivate & uninstall"`
 *   always match cleanly.
 * - Hard Invariant #6: Never blocks Android's `"Activate device admin app?"` prompt
 *   when text mentions activating device admin and does not contain `"deactivate"` or
 *   standalone `"uninstall"`.
 */
object AntiTamperClassifier {

    const val TARGET_APP_NAME_LOWER = "gemvault"
    const val TARGET_PACKAGE_LOWER = "com.example.gemvault"

    private val UNINSTALL_WORD_REGEX = Regex("""\buninstall\b""")
    private val STOP_WORD_REGEX = Regex("""\bstop\b""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    private val SETTINGS_TAMPER_PHRASES = listOf(
        "app info",
        "uninstall",
        "force stop",
        "disable",
        "clear storage",
        "clear data",
        "manage space",
        "deactivate",
        "device admin"
    )

    private val DEVICE_ADMIN_DEACTIVATE_PHRASES = listOf(
        "deactivate and uninstall",
        "deactivate this device admin",
        "remove device admin",
        "manage device admin",
        "this admin app is active",
        "device admin app"
    )

    private val PACKAGE_INSTALLER_UNINSTALL_PHRASES = listOf(
        "do you want to uninstall this app",
        "do you want to uninstall",
        "uninstall this app",
        "deactivate and uninstall",
        "delete this app",
        "uninstall"
    )

    private val CONFIRM_DIALOG_PHRASES = listOf(
        "are you sure",
        "deactivate and uninstall",
        "do you want to uninstall this app",
        "do you want to uninstall",
        "delete this app",
        "uninstall this app"
    )

    /**
     * Normalizes case, ampersands (`&` -> `and`), and repeated whitespace so OEM strings like
     * `"Deactivate & uninstall"` and `"Deactivate and uninstall"` match identically.
     */
    internal fun normalizeText(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

    fun referencesGemVault(texts: Iterable<String>): Boolean {
        for (raw in texts) {
            val lower = normalizeText(raw)
            if (lower.contains(TARGET_APP_NAME_LOWER) || lower.contains(TARGET_PACKAGE_LOWER)) {
                return true
            }
        }
        return false
    }

    /**
     * Returns `true` whenever Accessibility anti-tamper must stay active.
     * Crucially, this does NOT require `isDeviceAdminActive == true`: even if Device Admin is
     * inactive or deactivated mid-session, Accessibility continues blocking App info and
     * uninstall dialogs whenever Strict Mode or Uninstall Protection is enabled.
     */
    fun shouldEnforceAntiTamper(
        isStrictModeActive: Boolean,
        isUninstallProtected: Boolean,
        @Suppress("UNUSED_PARAMETER") isDeviceAdminActive: Boolean = false
    ): Boolean = isStrictModeActive || isUninstallProtected

    /**
     * Hard Invariant #6: explicitly allow Android's "Activate device admin app?" prompt
     * when text mentions activating device admin and does NOT contain "deactivate" or
     * standalone "uninstall". (Note: "uninstallation" in GemVault's explanation text does
     * not match the word-boundary regex.)
     */
    fun isDeviceAdminActivationAllowed(texts: Iterable<String>): Boolean {
        var sawActivate = false
        for (raw in texts) {
            val lower = normalizeText(raw)
            if (lower.isEmpty()) continue
            if (lower.contains("deactivate") || UNINSTALL_WORD_REGEX.containsMatchIn(lower)) {
                return false
            }
            if (lower.contains("activate device admin") ||
                lower.contains("activate this device admin")
            ) {
                sawActivate = true
            }
        }
        return sawActivate
    }

    fun isDialogOrDeviceAdminClass(className: String): Boolean {
        if (className.isBlank()) return false
        val lower = className.lowercase(Locale.ROOT)
        return lower.contains("alertdialog") ||
            lower.contains("dialog") ||
            lower.contains("deviceadminadd") ||
            lower.contains("deviceadminsettingsactivity")
    }

    fun isDeviceAdminClass(className: String): Boolean {
        if (className.isBlank()) return false
        val lower = className.lowercase(Locale.ROOT)
        return lower.contains("deviceadminadd") ||
            lower.contains("deviceadminsettingsactivity")
    }

    fun isCancelButtonCandidate(text: String, contentDesc: String, viewId: String): Boolean {
        val idLower = viewId.lowercase(Locale.ROOT)
        if (idLower == "android:id/button2" || idLower.endsWith(":id/button2") || idLower.endsWith("/cancel_button")) {
            return true
        }
        val t = text.trim().lowercase(Locale.ROOT)
        val d = contentDesc.trim().lowercase(Locale.ROOT)
        return t == "cancel" || d == "cancel"
    }

    fun classify(
        windows: List<TamperWindowSnapshot>,
        isStrictModeActive: Boolean,
        isUninstallProtected: Boolean,
        rules: ExternalDetectionRules = ExternalDetectionRules()
    ): AntiTamperDecision {
        if (!shouldEnforceAntiTamper(isStrictModeActive, isUninstallProtected)) {
            return AntiTamperDecision(shouldBlock = false)
        }
        if (windows.isEmpty()) {
            return AntiTamperDecision(shouldBlock = false)
        }

        // First pass: direct per-window matches (highest precision).
        // Prefer dialog/confirmation matches over underlying Settings App Info when both exist
        // so we click Cancel and fire GLOBAL_ACTION_BACK before HOME.
        var bestSettingsMatch: AntiTamperDecision? = null
        var sawGemVaultTamperWindow = false

        for (window in windows) {
            // Never inspect or match GemVault's own package or accessibility overlay windows.
            if (window.isAccessibilityOverlay) continue
            val pkg = window.packageName
            if (pkg.isBlank() || pkg.equals(TARGET_PACKAGE_LOWER, ignoreCase = true)) continue

            val normalizedTexts = window.texts.map(::normalizeText).filter { it.isNotEmpty() }
            if (normalizedTexts.isEmpty() && !isDeviceAdminClass(window.className)) continue

            // Hard Invariant #6: never block the Device Admin activation prompt.
            if (isDeviceAdminActivationAllowed(normalizedTexts)) {
                continue
            }

            val hasGemVault = referencesGemVault(normalizedTexts)
            val isPkgInstaller = ShortsDetectionRules.isPackageInstaller(pkg)
            val isSettings = ShortsDetectionRules.isSettingsPackage(pkg, rules)
            val isAdminCls = isDeviceAdminClass(window.className)
            val isDialog = window.isFloatingOrDialog || isDialogOrDeviceAdminClass(window.className)

            // (c) PackageInstaller uninstall confirmation popups referencing GemVault
            if (isPkgInstaller && hasGemVault) {
                val hasUninstallPhrase = normalizedTexts.any { text ->
                    PACKAGE_INSTALLER_UNINSTALL_PHRASES.any { text.contains(it) } ||
                        text.contains("are you sure")
                }
                if (hasUninstallPhrase) {
                    return AntiTamperDecision(
                        shouldBlock = true,
                        matchKind = TamperMatchKind.PACKAGE_INSTALLER_UNINSTALL,
                        preferDialogDismiss = true,
                        shouldClickCancel = true,
                        matchedPackage = pkg
                    )
                }
            }

            // (b) Device Admin deactivation screens / dialogs referencing GemVault
            if (hasGemVault && (isSettings || isAdminCls || isDialog)) {
                val hasDeactivatePhrase = normalizedTexts.any { text ->
                    DEVICE_ADMIN_DEACTIVATE_PHRASES.any { text.contains(it) }
                } || (normalizedTexts.any { it.contains("deactivate") } &&
                    (isAdminCls || normalizedTexts.any {
                        it.contains("device admin") || it.contains("admin app")
                    }))
                if (hasDeactivatePhrase) {
                    return AntiTamperDecision(
                        shouldBlock = true,
                        matchKind = TamperMatchKind.DEVICE_ADMIN_DEACTIVATION,
                        preferDialogDismiss = true,
                        shouldClickCancel = true,
                        matchedPackage = pkg
                    )
                }
            }

            // (a) Settings App Info (including initial "Computing..." frame) / App battery usage /
            // Storage / Accessibility tamper for GemVault
            if (isSettings && hasGemVault) {
                val hasTamperControl = normalizedTexts.any { text ->
                    SETTINGS_TAMPER_PHRASES.any { text.contains(it) }
                }
                val hasAccessibilityStop =
                    normalizedTexts.any { it.contains("accessibility") || it.contains("stop gemvault") } &&
                        normalizedTexts.any { STOP_WORD_REGEX.containsMatchIn(it) }
                if (hasTamperControl || hasAccessibilityStop) {
                    sawGemVaultTamperWindow = true
                    val candidate = AntiTamperDecision(
                        shouldBlock = true,
                        matchKind = TamperMatchKind.SETTINGS_APP_INFO,
                        preferDialogDismiss = isDialog,
                        shouldClickCancel = isDialog,
                        matchedPackage = pkg
                    )
                    if (isDialog) {
                        bestSettingsMatch = candidate
                    } else if (bestSettingsMatch == null) {
                        bestSettingsMatch = candidate
                    }
                }
            }
        }

        // Second pass: floating confirmation AlertDialog / PackageInstaller popup layered over
        // an already-matched GemVault Settings tamper window (Motorola Hello UI often omits the
        // app name inside the "Are you sure?" / "Deactivate & uninstall" popup window itself).
        if (sawGemVaultTamperWindow) {
            for (window in windows) {
                if (window.isAccessibilityOverlay) continue
                val pkg = window.packageName
                if (pkg.isBlank() || pkg.equals(TARGET_PACKAGE_LOWER, ignoreCase = true)) continue
                val isPkgInstaller = ShortsDetectionRules.isPackageInstaller(pkg)
                val isSettings = ShortsDetectionRules.isSettingsPackage(pkg, rules)
                val isSystemDialog = pkg == "android"
                val isDialog = window.isFloatingOrDialog || isDialogOrDeviceAdminClass(window.className)
                if (!isDialog && !isPkgInstaller) continue
                if (!isPkgInstaller && !isSettings && !isSystemDialog) continue

                val normalizedTexts = window.texts.map(::normalizeText).filter { it.isNotEmpty() }
                if (isDeviceAdminActivationAllowed(normalizedTexts)) continue

                val hasConfirm = normalizedTexts.any { text ->
                    CONFIRM_DIALOG_PHRASES.any { text.contains(it) }
                }
                if (hasConfirm) {
                    val kind = if (isPkgInstaller) {
                        TamperMatchKind.PACKAGE_INSTALLER_UNINSTALL
                    } else if (normalizedTexts.any {
                            it.contains("deactivate") ||
                                it.contains("device admin") ||
                                it.contains("this admin app is active")
                        }
                    ) {
                        TamperMatchKind.DEVICE_ADMIN_DEACTIVATION
                    } else {
                        TamperMatchKind.SETTINGS_APP_INFO
                    }
                    return AntiTamperDecision(
                        shouldBlock = true,
                        matchKind = kind,
                        preferDialogDismiss = true,
                        shouldClickCancel = true,
                        matchedPackage = pkg
                    )
                }
            }
        }

        return bestSettingsMatch ?: AntiTamperDecision(shouldBlock = false)
    }
}
