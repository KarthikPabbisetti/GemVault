package com.example.gemvault.data.usage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.gemvault.data.local.dao.AppCategoryDao
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.model.AppBucket
import java.util.Locale

/**
 * Smart default package classifications and runtime fallback classifier so apps are categorized
 * out-of-the-box into Distracting, Productive, Others, and Always Allowed (emergency/UPI/dialer).
 */
object AppCategoryClassifier {

    private val DISTRACTING_PACKAGES = setOf(
        "com.google.android.youtube",
        "com.instagram.android",
        "com.instagram.lite",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.facebook.orca",
        "com.snapchat.android",
        "com.reddit.frontpage",
        "com.twitter.android",
        "com.twitter.android.lite",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.netflix.mediaclient",
        "org.lichess.mobileapp",
        "com.chess",
        "com.discord",
        "in.startv.hotstar",
        "com.amazon.avod.thirdpartyclient",
        "com.supercell.clashroyale",
        "com.supercell.clashofclans",
        "com.pubg.imobile",
        "com.dts.freefireth"
    )

    private val PRODUCTIVE_PACKAGES = setOf(
        "com.example.gemvault",
        "digital.allen.study",
        "in.allen.allenapp",
        "com.allen.digital",
        "xyz.penpencil.physicswala",
        "com.google.android.apps.bard",
        "com.openai.chatgpt",
        "com.anthropic.claude",
        "com.ichi2.anki",
        "notion.id",
        "md.obsidian",
        "com.adobe.reader",
        "com.google.android.apps.pdfviewer",
        "com.google.android.apps.nbu.files",
        "com.google.android.documentsui",
        "com.google.android.keep",
        "com.google.android.apps.classroom",
        "com.google.android.apps.docs",
        "com.google.android.apps.docs.editors.docs",
        "com.google.android.apps.docs.editors.sheets",
        "com.google.android.calculator",
        "com.sec.android.app.popupcalculator",
        "com.miui.calculator",
        "org.khanacademy.android",
        "com.byjus.thelearningapp",
        "com.microsoft.office.word"
    )

    private val ALWAYS_ALLOWED_PACKAGES = setOf(
        "com.example.gemvault",
        "com.android.systemui",
        "com.android.server.telecom",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.phone",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.samsung.android.app.contacts",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.android.emergency",
        "com.google.android.apps.safetyhub",
        "com.android.cellbroadcastreceiver",
        "com.google.android.cellbroadcastreceiver",
        "com.google.android.gms",
        "com.google.android.providers.media.module",
        "com.android.providers.media.module",
        "com.google.android.documentsui",
        "com.android.documentsui",
        "com.android.intentresolver",
        "com.google.android.apps.nbu.paisa.user", // GPay
        "com.google.android.apps.walletnfcrel",   // Google Wallet
        "com.phonepe.app",                        // PhonePe
        "com.sbi.lotusintouch",                   // YONO SBI
        "com.sbi.SBIFreedomPlus",                 // YONO Lite SBI
        "net.one97.paytm",                        // Paytm
        "in.org.npci.upiapp",                     // BHIM UPI
        "com.dreamplug.androidapp",               // CRED
        "com.csam.icici.bank.imobile",            // iMobile Pay
        "com.snapwork.hdfc",                      // HDFC MobileBanking
        "com.axis.mobile",                        // Axis Mobile
        "com.upi.axispay",                        // Axis Pay
        "com.msf.kbank.mobile",                   // Kotak Mobile Banking
        "com.kotak811.app",                       // Kotak811
        "com.freecharge.android",                 // Freecharge
        "com.mobikwik_new",                       // MobiKwik
        "com.paypal.android.p2pmobile"            // PayPal
    )

    fun isStudyEssentialPackage(packageName: String): Boolean =
        packageName != "com.example.gemvault" && packageName in PRODUCTIVE_PACKAGES

    fun defaultStudyHomePackages(installedPackages: Set<String>): Set<String> =
        installedPackages
            .filterTo(LinkedHashSet()) { pkg -> isStudyEssentialPackage(pkg) }

    fun defaultEntities(nowMs: Long = System.currentTimeMillis()): List<AppCategoryEntity> {
        val entries = linkedMapOf<String, AppCategoryEntity>()
        DISTRACTING_PACKAGES.forEach { pkg ->
            entries[pkg] = AppCategoryEntity(
                packageName = pkg,
                bucket = AppBucket.DISTRACTING,
                isUserOverridden = false,
                isAlwaysAllowed = false,
                updatedAtMs = nowMs
            )
        }
        PRODUCTIVE_PACKAGES.forEach { pkg ->
            entries[pkg] = AppCategoryEntity(
                packageName = pkg,
                bucket = AppBucket.PRODUCTIVE,
                isUserOverridden = false,
                isAlwaysAllowed = pkg in ALWAYS_ALLOWED_PACKAGES,
                updatedAtMs = nowMs
            )
        }
        ALWAYS_ALLOWED_PACKAGES.forEach { pkg ->
            val existing = entries[pkg]
            entries[pkg] = AppCategoryEntity(
                packageName = pkg,
                bucket = existing?.bucket ?: AppBucket.OTHERS,
                isUserOverridden = false,
                isAlwaysAllowed = true,
                updatedAtMs = nowMs
            )
        }
        return entries.values.toList()
    }

    suspend fun ensureDefaultsSeeded(dao: AppCategoryDao) {
        dao.insertAllIgnore(defaultEntities())
    }

    fun isAlwaysAllowed(
        packageName: String,
        dbCategory: AppCategoryEntity?
    ): Boolean {
        if (packageName in ALWAYS_ALLOWED_PACKAGES) return true
        if (dbCategory?.isAlwaysAllowed == true) return true
        val lower = packageName.lowercase(Locale.ROOT)
        return lower.contains("dialer") ||
            lower.contains("telecom") ||
            lower.contains("incallui") ||
            lower.contains("emergency") ||
            lower.contains("safetyhub") ||
            lower.contains("systemui") ||
            lower.contains("cellbroadcast") ||
            lower.contains("contacts") ||
            lower.contains("deskclock") ||
            lower.contains("clockpackage")
    }

    fun resolveBucket(
        packageName: String,
        dbCategories: Map<String, AppCategoryEntity>,
        context: Context? = null
    ): AppBucket {
        dbCategories[packageName]?.let { return it.bucket }
        if (packageName in DISTRACTING_PACKAGES) return AppBucket.DISTRACTING
        if (packageName in PRODUCTIVE_PACKAGES) return AppBucket.PRODUCTIVE

        if (context != null) {
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getApplicationInfo(
                        packageName,
                        PackageManager.ApplicationInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getApplicationInfo(packageName, 0)
                }
            }.getOrNull()

            if (appInfo != null) {
                when (appInfo.category) {
                    ApplicationInfo.CATEGORY_GAME,
                    ApplicationInfo.CATEGORY_SOCIAL,
                    ApplicationInfo.CATEGORY_VIDEO -> return AppBucket.DISTRACTING
                    ApplicationInfo.CATEGORY_PRODUCTIVITY -> return AppBucket.PRODUCTIVE
                }
            }
        }

        val lower = packageName.lowercase(Locale.ROOT)
        return when {
            lower.contains("game") ||
                lower.contains("chess") ||
                lower.contains("lichess") ||
                lower.contains("reels") ||
                lower.contains("shorts") ||
                lower.contains("tiktok") -> AppBucket.DISTRACTING
            lower.contains("allen") ||
                lower.contains("anki") ||
                lower.contains("notion") ||
                lower.contains("pdf") ||
                lower.contains("docs") ||
                lower.contains("calculator") ||
                lower.contains("ncert") ||
                lower.contains("khan") -> AppBucket.PRODUCTIVE
            else -> AppBucket.OTHERS
        }
    }
}
