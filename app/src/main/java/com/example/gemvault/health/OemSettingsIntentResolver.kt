package com.example.gemvault.health

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

data class IntentCandidate(
    val label: String,
    val intent: Intent,
    val isFallback: Boolean = false
)

sealed interface OemLaunchResult {
    data class LaunchedSpecific(val label: String) : OemLaunchResult
    data class LaunchedFallback(val label: String) : OemLaunchResult
    data class ManualInstructionOnly(val reason: String) : OemLaunchResult
    data class Failed(val reason: String) : OemLaunchResult
}

/**
 * Crash-safe OEM settings deep-link builder and launcher.
 * Handles unexported activities, missing vendor screens, and `SecurityException` on Android 14–16
 * by cascading to safe standard Android settings fallbacks.
 */
object OemSettingsIntentResolver {

    fun buildCandidateIntents(
        target: OemDeepLinkTarget,
        packageName: String,
        appLabel: String = "GemVault",
        sdkInt: Int = Build.VERSION.SDK_INT
    ): List<IntentCandidate> {
        val packageUri = Uri.parse("package:$packageName")

        fun appDetailsFallback() = IntentCandidate(
            label = "App Info Settings",
            intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
            isFallback = true
        )

        fun ignoreBatteryFallback() = IntentCandidate(
            label = "Battery Optimization Settings",
            intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            isFallback = true
        )

        fun componentIntent(pkg: String, cls: String, configure: Intent.() -> Unit = {}) =
            Intent().apply {
                component = ComponentName(pkg, cls)
                configure()
            }

        return when (target) {
            OemDeepLinkTarget.XIAOMI_AUTOSTART -> listOf(
                IntentCandidate(
                    label = "Xiaomi Autostart",
                    intent = componentIntent(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"
                    )
                ),
                IntentCandidate(
                    label = "Xiaomi Permissions Editor",
                    intent = componentIntent(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity"
                    ) {
                        putExtra("extra_pkgname", packageName)
                    }
                ),
                appDetailsFallback()
            )

            OemDeepLinkTarget.XIAOMI_BATTERY_SAVER -> listOf(
                IntentCandidate(
                    label = "Xiaomi Battery Saver",
                    intent = componentIntent(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                    ) {
                        putExtra("package_name", packageName)
                        putExtra("package_label", appLabel)
                    }
                ),
                IntentCandidate(
                    label = "Request Ignore Battery Optimizations",
                    intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
                ),
                ignoreBatteryFallback(),
                appDetailsFallback()
            )

            OemDeepLinkTarget.XIAOMI_BACKGROUND_POPUP -> listOf(
                IntentCandidate(
                    label = "Xiaomi App Permissions Editor",
                    intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                        setClassName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.permissions.PermissionsEditorActivity"
                        )
                        putExtra("extra_pkgname", packageName)
                    }
                ),
                IntentCandidate(
                    label = "Xiaomi App Permissions",
                    intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                        putExtra("extra_pkgname", packageName)
                    }
                ),
                appDetailsFallback()
            )

            OemDeepLinkTarget.SAMSUNG_BATTERY_LIMITS -> listOf(
                IntentCandidate(
                    label = "Samsung Device Care Battery (lool)",
                    intent = componentIntent(
                        "com.samsung.android.lool",
                        "com.samsung.android.sm.battery.ui.BatteryActivity"
                    )
                ),
                IntentCandidate(
                    label = "Samsung Device Care Battery UI (lool)",
                    intent = componentIntent(
                        "com.samsung.android.lool",
                        "com.samsung.android.sm.ui.battery.BatteryActivity"
                    )
                ),
                IntentCandidate(
                    label = "Samsung Smart Manager Battery",
                    intent = componentIntent(
                        "com.samsung.android.sm",
                        "com.samsung.android.sm.battery.ui.BatteryActivity"
                    )
                ),
                IntentCandidate(
                    label = "Samsung Smart Manager Battery (CN)",
                    intent = componentIntent(
                        "com.samsung.android.sm_cn",
                        "com.samsung.android.sm.ui.battery.BatteryActivity"
                    )
                ),
                ignoreBatteryFallback(),
                appDetailsFallback()
            )

            OemDeepLinkTarget.OPPO_REALME_ONEPLUS_AUTOSTART -> listOf(
                IntentCandidate(
                    label = "ColorOS Startup Manager",
                    intent = componentIntent(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                    )
                ),
                IntentCandidate(
                    label = "ColorOS Startup App List",
                    intent = componentIntent(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.startupapp.StartupAppListActivity"
                    )
                ),
                IntentCandidate(
                    label = "Oplus Startup Manager",
                    intent = componentIntent(
                        "com.oplus.safecenter",
                        "com.oplus.safecenter.permission.startup.StartupAppListActivity"
                    )
                ),
                IntentCandidate(
                    label = "OnePlus Chain Launch",
                    intent = componentIntent(
                        "com.oneplus.security",
                        "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"
                    )
                ),
                appDetailsFallback()
            )

            OemDeepLinkTarget.OPPO_REALME_ONEPLUS_BATTERY -> listOf(
                IntentCandidate(
                    label = "Oplus Power Usage",
                    intent = componentIntent(
                        "com.oplus.battery",
                        "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"
                    )
                ),
                IntentCandidate(
                    label = "ColorOS Power Usage",
                    intent = componentIntent(
                        "com.coloros.oppoguardelf",
                        "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"
                    )
                ),
                ignoreBatteryFallback(),
                appDetailsFallback()
            )

            OemDeepLinkTarget.VIVO_IQOO_AUTOSTART -> listOf(
                IntentCandidate(
                    label = "Vivo Background Startup Manager",
                    intent = componentIntent(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                    )
                ),
                IntentCandidate(
                    label = "iQOO Whitelist",
                    intent = componentIntent(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                    )
                ),
                IntentCandidate(
                    label = "iQOO Background Startup",
                    intent = componentIntent(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                    )
                ),
                appDetailsFallback()
            )

            OemDeepLinkTarget.VIVO_IQOO_HIGH_BACKGROUND_POWER -> listOf(
                IntentCandidate(
                    label = "Vivo High Background Power",
                    intent = componentIntent(
                        "com.vivo.abe",
                        "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"
                    )
                ),
                IntentCandidate(
                    label = "iQOO Background Startup",
                    intent = componentIntent(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                    )
                ),
                ignoreBatteryFallback(),
                appDetailsFallback()
            )

            OemDeepLinkTarget.ANDROID_IGNORE_BATTERY_OPTIMIZATIONS -> listOf(
                IntentCandidate(
                    label = "Request Ignore Battery Optimizations",
                    intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
                ),
                ignoreBatteryFallback(),
                appDetailsFallback()
            )

            OemDeepLinkTarget.ANDROID_EXACT_ALARM_SETTINGS -> buildList {
                if (sdkInt >= Build.VERSION_CODES.S) {
                    add(
                        IntentCandidate(
                            label = "Exact Alarm Settings",
                            intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
                        )
                    )
                }
                add(appDetailsFallback())
            }

            OemDeepLinkTarget.ANDROID_ACCESSIBILITY_SETTINGS -> listOf(
                IntentCandidate(
                    label = "Accessibility Settings",
                    intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                ),
                IntentCandidate(
                    label = "Device Settings",
                    intent = Intent(Settings.ACTION_SETTINGS),
                    isFallback = true
                )
            )

            OemDeepLinkTarget.ANDROID_APP_DETAILS -> listOf(appDetailsFallback())

            OemDeepLinkTarget.MANUAL_RECENTS_LOCK -> emptyList()
        }
    }

    fun launchTarget(
        context: Context,
        target: OemDeepLinkTarget,
        appLabel: String = "GemVault"
    ): OemLaunchResult {
        if (target == OemDeepLinkTarget.MANUAL_RECENTS_LOCK) {
            return OemLaunchResult.ManualInstructionOnly(
                "Lock GemVault manually in the Recent Apps switcher."
            )
        }
        val candidates = buildCandidateIntents(
            target = target,
            packageName = context.packageName,
            appLabel = appLabel
        )
        val pm = context.packageManager
        for (candidate in candidates) {
            val launchIntent = Intent(candidate.intent).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            if (launchIntent.resolveActivity(pm) == null) continue
            try {
                context.startActivity(launchIntent)
                return if (candidate.isFallback) {
                    OemLaunchResult.LaunchedFallback(candidate.label)
                } else {
                    OemLaunchResult.LaunchedSpecific(candidate.label)
                }
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        return OemLaunchResult.Failed("No compatible settings screen found for $target")
    }
}
