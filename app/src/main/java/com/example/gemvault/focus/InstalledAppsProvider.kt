package com.example.gemvault.focus

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.example.gemvault.data.usage.AppCategoryClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isCommonDistraction: Boolean
)

/**
 * Loads user-launchable installed apps for the Blocked Apps selector without relying on
 * invasive package queries beyond standard LAUNCHER intents.
 */
object InstalledAppsProvider {

    val COMMON_DISTRACTING_PACKAGES = setOf(
        "com.google.android.youtube",
        "com.instagram.android",
        "com.facebook.katana",
        "com.snapchat.android",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.twitter.android",
        "com.reddit.frontpage",
        "com.netflix.mediaclient",
        "com.discord",
        "in.startv.hotstar"
    )

    val FALLBACK_SUGGESTIONS = listOf(
        InstalledAppItem("com.google.android.youtube", "YouTube", true),
        InstalledAppItem("com.instagram.android", "Instagram", true),
        InstalledAppItem("com.reddit.frontpage", "Reddit", true),
        InstalledAppItem("com.snapchat.android", "Snapchat", true),
        InstalledAppItem("com.twitter.android", "X (Twitter)", true),
        InstalledAppItem("com.discord", "Discord", true)
    )

    suspend fun loadLaunchableApps(context: Context): List<InstalledAppItem> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val ownPackage = context.packageName
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = runCatching {
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())

            val discovered = resolveInfos
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == ownPackage) return@mapNotNull null
                    val appInfo = info.activityInfo.applicationInfo
                    val isPureSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                        pkg !in COMMON_DISTRACTING_PACKAGES &&
                        !AppCategoryClassifier.isStudyEssentialPackage(pkg)
                    if (isPureSystem) return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                    InstalledAppItem(
                        packageName = pkg,
                        label = label,
                        isCommonDistraction = pkg in COMMON_DISTRACTING_PACKAGES
                    )
                }
                .distinctBy { it.packageName }
                .sortedWith(
                    compareByDescending<InstalledAppItem> { it.isCommonDistraction }
                        .thenBy { it.label.lowercase() }
                )

            if (discovered.isNotEmpty()) discovered else FALLBACK_SUGGESTIONS
        }
}
