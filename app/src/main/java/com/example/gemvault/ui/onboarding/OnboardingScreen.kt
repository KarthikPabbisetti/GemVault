package com.example.gemvault.ui.onboarding

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.example.gemvault.data.local.GemVaultDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.gemvault.AppDeviceAdminReceiver
import com.example.gemvault.DetoxShieldController
import com.example.gemvault.ShortsBlockerService
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.formatMinuteOfDayAmPm
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultSwitch
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.GemVaultUltraFocusCard
import com.example.gemvault.ui.theme.obsidianForestGlow

private data class OnboardingPermissionsState(
    val hasAccessibility: Boolean = false,
    val hasUsageAccess: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasNotifications: Boolean = false,
    val hasDeviceAdmin: Boolean = false
) {
    val allMandatoryGranted: Boolean
        get() = hasAccessibility && hasUsageAccess && hasOverlay && hasNotifications
}

private fun readOnboardingPermissions(context: Context): OnboardingPermissionsState {
    val appContext = context.applicationContext
    val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val adminComponent = ComponentName(appContext, AppDeviceAdminReceiver::class.java)
    val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    return OnboardingPermissionsState(
        hasAccessibility = DetoxShieldController.isAccessibilityServiceEnabled(
            appContext,
            ShortsBlockerService::class.java
        ),
        hasUsageAccess = UsageStatsStitcher.hasUsageAccess(appContext),
        hasOverlay = Settings.canDrawOverlays(appContext),
        hasNotifications = hasNotifications,
        hasDeviceAdmin = dpm.isAdminActive(adminComponent)
    )
}

@Composable
fun OnboardingScreen(
    prefs: UserPreferences,
    onSetStep: (Int) -> Unit,
    onSaveExamAndYear: (String, Int) -> Unit,
    onSaveGoalAndSchedule: (goalMinutes: Int, startMinute: Int, endMinute: Int, isStrict: Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onCompleteOnboarding: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = GemVaultTheme.colors
    var selectedExam by rememberSaveable(prefs.selectedExam) { mutableStateOf(prefs.selectedExam) }
    var targetYear by rememberSaveable(prefs.targetYear) { mutableIntStateOf(prefs.targetYear) }
    var goalMinutes by rememberSaveable(prefs.dailyFocusGoalMinutes) {
        mutableIntStateOf(prefs.dailyFocusGoalMinutes)
    }
    var scheduleStartMinute by rememberSaveable { mutableIntStateOf(360) } // 06:00 AM
    var scheduleEndMinute by rememberSaveable { mutableIntStateOf(480) }   // 08:00 AM
    var scheduleStrict by rememberSaveable { mutableStateOf(false) }
    var scheduleEditedInSession by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!scheduleEditedInSession) {
            val persisted = withContext(Dispatchers.IO) {
                GemVaultDatabase.getInstance(context.applicationContext)
                    .scheduleDao()
                    .getById(1L)
            }
            if (persisted != null && !scheduleEditedInSession) {
                scheduleStartMinute = persisted.startMinuteOfDay
                scheduleEndMinute = persisted.endMinuteOfDay
                scheduleStrict = persisted.isStrict
            }
        }
    }

    var permState by remember { mutableStateOf(readOnboardingPermissions(context)) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val updated = readOnboardingPermissions(context)
        permState = updated
        if (!granted && !updated.hasNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permState = readOnboardingPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val step = prefs.onboardingStep.coerceIn(0, UserPreferencesRepository.MAX_ONBOARDING_STEP)

    BackHandler(enabled = step > 0) {
        onSetStep(step - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .obsidianForestGlow()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // Top Header with Back / Progress (Skip removed; mandatory 5-step flow)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step > 0) {
                IconButton(onClick = { onSetStep(step - 1) }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = colors.textPrimary
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(48.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "STEP ${step + 1} OF 5",
                    style = GemVaultNumericStyles.BadgeCount,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (step + 1) / 5f },
                    modifier = Modifier
                        .width(120.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(100.dp)),
                    color = colors.primaryAccent,
                    trackColor = colors.ringTrack,
                    strokeCap = StrokeCap.Round
                )
            }

            Spacer(modifier = Modifier.width(48.dp))
        }

        // Step Body
        AnimatedContent(
            targetState = step,
            modifier = Modifier.weight(1f),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "onboarding_step"
        ) { currentStep ->
            when (currentStep) {
                0 -> WelcomeStep()
                1 -> ExamAndYearStep(
                    selectedExam = selectedExam,
                    targetYear = targetYear,
                    onSelectExam = {
                        selectedExam = it
                        onSaveExamAndYear(it, targetYear)
                    },
                    onSelectYear = {
                        targetYear = it
                        onSaveExamAndYear(selectedExam, it)
                    }
                )
                2 -> GoalAndFirstScheduleStep(
                    goalMinutes = goalMinutes,
                    onGoalMinutesChange = { goalMinutes = it.coerceIn(30, 960) },
                    scheduleStartMinute = scheduleStartMinute,
                    scheduleEndMinute = scheduleEndMinute,
                    onSelectSlot = { start, end ->
                        scheduleEditedInSession = true
                        scheduleStartMinute = start
                        scheduleEndMinute = end
                    },
                    scheduleStrict = scheduleStrict,
                    onStrictChange = {
                        scheduleEditedInSession = true
                        scheduleStrict = it
                    }
                )
                3 -> DoneStep(
                    selectedExam = selectedExam,
                    targetYear = targetYear,
                    goalMinutes = goalMinutes,
                    scheduleStartMinute = scheduleStartMinute,
                    scheduleEndMinute = scheduleEndMinute,
                    scheduleStrict = scheduleStrict
                )
                else -> ActivatePermissionsStep(
                    permState = permState,
                    onAllowAccessibility = onOpenAccessibilitySettings,
                    onAllowUsageAccess = onRequestUsageAccess,
                    onAllowOverlay = onRequestOverlayPermission,
                    onAllowNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }
                        }
                    },
                    onAllowDeviceAdmin = onRequestDeviceAdmin
                )
            }
        }

        // Pinned CTA Footer
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 20.dp)
        ) {
            val buttonLabel = when (step) {
                0 -> "Get started"
                1 -> "Continue"
                2 -> "Save goal & schedule"
                3 -> "Next"
                else -> "Finish & Enter GemVault"
            }
            val buttonEnabled = if (step == 4) permState.allMandatoryGranted else true
            GemVaultPrimaryPillButton(
                text = buttonLabel,
                enabled = buttonEnabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    when (step) {
                        0 -> onSetStep(1)
                        1 -> {
                            onSaveExamAndYear(selectedExam, targetYear)
                            onSetStep(2)
                        }
                        2 -> {
                            onSaveGoalAndSchedule(
                                goalMinutes,
                                scheduleStartMinute,
                                scheduleEndMinute,
                                scheduleStrict
                            )
                            onSetStep(3)
                        }
                        3 -> onSetStep(4)
                        else -> if (permState.allMandatoryGranted) {
                            onCompleteOnboarding()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun WelcomeStep() {
    val colors = GemVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        // Regain-inspired ring & shield emblem
        Box(
            modifier = Modifier.size(132.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawArc(
                    color = colors.ringTrack,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = colors.primaryAccent,
                    startAngle = -90f,
                    sweepAngle = 280f,
                    useCenter = false,
                    style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(colors.segmentedSelectedFill),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.HourglassTop,
                    contentDescription = null,
                    tint = colors.segmentedSelectedText,
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Reclaim your\ndeepest focus",
            style = MaterialTheme.typography.displayMedium,
            color = colors.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Built for competitive exams and distraction-free study. Offline-first, zero tracking, zero dark patterns.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WelcomeFeatureRow(
                icon = Icons.Rounded.Shield,
                title = "Shorts & Reels Shield",
                subtitle = "Stop doomscrolling automatically while keeping lectures & search open."
            )
            WelcomeFeatureRow(
                icon = Icons.Rounded.CalendarMonth,
                title = "Scheduled Study Locks",
                subtitle = "Lock distracting apps during morning study and night wind-down blocks."
            )
            WelcomeFeatureRow(
                icon = Icons.Rounded.Lock,
                title = "Strict Mode Integrity",
                subtitle = "Reboot-safe timers and uninstall guards keep you locked in."
            )
        }
    }
}

@Composable
private fun WelcomeFeatureRow(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.segmentedSelectedFill),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.segmentedSelectedText,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamAndYearStep(
    selectedExam: String,
    targetYear: Int,
    onSelectExam: (String) -> Unit,
    onSelectYear: (Int) -> Unit
) {
    val colors = GemVaultTheme.colors
    val baseYear = remember { LocalDate.now().year }
    val years = remember(baseYear) { (0..3).map { baseYear + it } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Choose your\nfocus track",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Personalizes your subject tags and daily focus target.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = "EXAM OR TRACK",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            UserPreferencesRepository.EXAM_OPTIONS.forEach { exam ->
                val isSelected = selectedExam == exam
                Surface(
                    onClick = { onSelectExam(exam) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) colors.segmentedSelectedFill else colors.cardSurface,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) colors.primaryAccent else colors.cardBorder
                    )
                ) {
                    Text(
                        text = exam,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.segmentedSelectedText else colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(26.dp))

        Text(
            text = "TARGET YEAR",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            years.forEach { year ->
                val isSelected = targetYear == year
                Surface(
                    onClick = { onSelectYear(year) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) colors.segmentedSelectedFill else colors.cardSurface,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) colors.primaryAccent else colors.cardBorder
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = year.toString(),
                            style = GemVaultNumericStyles.BadgeCount,
                            color = if (isSelected) colors.segmentedSelectedText else colors.textPrimary
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        GemVaultCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = colors.primaryAccent
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Subject tags (Physics, Chemistry, Maths, Computer Science) are pre-loaded so you can track hours per subject right away.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun GoalAndFirstScheduleStep(
    goalMinutes: Int,
    onGoalMinutesChange: (Int) -> Unit,
    scheduleStartMinute: Int,
    scheduleEndMinute: Int,
    onSelectSlot: (Int, Int) -> Unit,
    scheduleStrict: Boolean,
    onStrictChange: (Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    val goalPresets = listOf(240, 360, 480, 600, 720)
    val slotPresets = listOf(
        Triple("05:30 - 07:30 AM", 330, 450),
        Triple("06:00 - 08:00 AM", 360, 480),
        Triple("07:00 - 09:00 AM", 420, 540),
        Triple("09:00 - 11:00 PM", 1260, 1380)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Daily goal &\nfirst routine",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary
        )

        GemVaultCard {
            Text(
                text = "DAILY FOCUS GOAL",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { onGoalMinutesChange(goalMinutes - 30) },
                    shape = CircleShape,
                    color = colors.elevatedSheet,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease goal", tint = colors.textPrimary)
                    }
                }
                Text(
                    text = formatCompactMinutes(goalMinutes),
                    style = GemVaultNumericStyles.RingStat,
                    color = colors.primaryAccentBright
                )
                Surface(
                    onClick = { onGoalMinutesChange(goalMinutes + 30) },
                    shape = CircleShape,
                    color = colors.actionCircleFill,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase goal", tint = colors.actionCircleIcon)
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                goalPresets.forEach { preset ->
                    val selected = goalMinutes == preset
                    Surface(
                        onClick = { onGoalMinutesChange(preset) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.elevatedSheet,
                        border = BorderStroke(1.dp, if (selected) colors.primaryAccent else colors.cardBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatCompactMinutes(preset),
                                style = GemVaultNumericStyles.BadgeCount,
                                color = if (selected) colors.segmentedSelectedText else colors.textSecondary
                            )
                        }
                    }
                }
            }
        }

        GemVaultCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📚",
                    style = MaterialTheme.typography.headlineMedium
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = onboardingScheduleTitle(scheduleStartMinute),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${formatMinuteOfDayAmPm(scheduleStartMinute)} - ${formatMinuteOfDayAmPm(scheduleEndMinute)} • Daily",
                        style = GemVaultNumericStyles.BadgeCount,
                        color = colors.primaryAccentBright
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                slotPresets.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { (label, start, end) ->
                            val selected = scheduleStartMinute == start && scheduleEndMinute == end
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) colors.segmentedSelectedFill else colors.elevatedSheet
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) colors.primaryAccent else colors.cardBorder,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectSlot(start, end) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = GemVaultNumericStyles.BadgeCount,
                                    color = if (selected) colors.segmentedSelectedText else colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Strict schedule lock",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Blocks pausing or skipping once started",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
                GemVaultSwitch(
                    checked = scheduleStrict,
                    onCheckedChange = onStrictChange
                )
            }
        }
    }
}

@Composable
private fun DoneStep(
    selectedExam: String,
    targetYear: Int,
    goalMinutes: Int,
    scheduleStartMinute: Int,
    scheduleEndMinute: Int,
    scheduleStrict: Boolean
) {
    val colors = GemVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(colors.segmentedSelectedFill),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = colors.segmentedSelectedText,
                modifier = Modifier.size(48.dp)
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Your Focus Vault\nis ready",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Everything is saved locally on your device.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.height(24.dp))

        GemVaultCard {
            SummaryRow("Exam Track", "$selectedExam $targetYear")
            Spacer(modifier = Modifier.height(12.dp))
            SummaryRow("Daily Focus Goal", formatCompactMinutes(goalMinutes))
            Spacer(modifier = Modifier.height(12.dp))
            SummaryRow(
                "First Schedule",
                "${onboardingScheduleTitle(scheduleStartMinute)} (${formatMinuteOfDayAmPm(scheduleStartMinute)} - ${formatMinuteOfDayAmPm(scheduleEndMinute)})"
            )
            Spacer(modifier = Modifier.height(12.dp))
            SummaryRow("Strict Mode", if (scheduleStrict) "Enabled" else "Flexible")
        }

        Spacer(modifier = Modifier.height(14.dp))

        GemVaultUltraFocusCard(
            title = "Pro Tip: Shorts & Reels Shield",
            subtitle = "Turn on Accessibility in the Blocks tab anytime to auto-exit YouTube Shorts & Instagram Reels.",
            trailing = {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = colors.ultraFocusOnCard
                )
            }
        )
    }
}

private fun onboardingScheduleTitle(startMinuteOfDay: Int): String =
    if (startMinuteOfDay >= 18 * 60) "Evening Study" else "Morning Study"

@Composable
private fun SummaryRow(label: String, value: String) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Text(
            text = value,
            style = GemVaultNumericStyles.BadgeCount,
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ActivatePermissionsStep(
    permState: OnboardingPermissionsState,
    onAllowAccessibility: () -> Unit,
    onAllowUsageAccess: () -> Unit,
    onAllowOverlay: () -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowDeviceAdmin: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Activate Permissions",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary
        )
        Text(
            text = "Enable the core shields below so App Limits, Shorts blocking, and Focus timers work with 100% reliability.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))

        PermissionOnboardingCard(
            icon = Icons.Rounded.AccessibilityNew,
            title = "Accessibility Service",
            subtitle = "App, Shorts & Website blocking",
            badgeLabel = "Required",
            isGranted = permState.hasAccessibility,
            onAllowClick = onAllowAccessibility
        )

        PermissionOnboardingCard(
            icon = Icons.Rounded.BarChart,
            title = "Usage Access",
            subtitle = "Screen Time & App Limits",
            badgeLabel = "Required",
            isGranted = permState.hasUsageAccess,
            onAllowClick = onAllowUsageAccess
        )

        PermissionOnboardingCard(
            icon = Icons.Rounded.Layers,
            title = "Display Over Other Apps",
            subtitle = "Calm Lock & Floating Timer",
            badgeLabel = "Required",
            isGranted = permState.hasOverlay,
            onAllowClick = onAllowOverlay
        )

        PermissionOnboardingCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "Notifications",
            subtitle = "Live Focus Timer",
            badgeLabel = "Required",
            isGranted = permState.hasNotifications,
            onAllowClick = onAllowNotifications
        )

        PermissionOnboardingCard(
            icon = Icons.Rounded.AdminPanelSettings,
            title = "Device Admin / Strict Mode",
            subtitle = "Prevents Strict Mode permission popups mid-session",
            badgeLabel = "Optional",
            isGranted = permState.hasDeviceAdmin,
            onAllowClick = onAllowDeviceAdmin
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionOnboardingCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeLabel: String,
    isGranted: Boolean,
    onAllowClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isGranted) colors.segmentedSelectedFill else colors.elevatedSheet)
                    .border(
                        1.dp,
                        if (isGranted) colors.primaryAccent else colors.cardBorder,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isGranted) colors.segmentedSelectedText else colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = colors.elevatedSheet,
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (badgeLabel == "Required") colors.primaryAccentBright else colors.textMuted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isGranted) {
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = colors.segmentedSelectedFill,
                    border = BorderStroke(1.dp, colors.primaryAccent)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colors.segmentedSelectedText,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Granted",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.segmentedSelectedText,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Surface(
                    onClick = onAllowClick,
                    shape = RoundedCornerShape(100.dp),
                    color = colors.actionCircleFill
                ) {
                    Text(
                        text = "Allow",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.actionCircleIcon,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}
