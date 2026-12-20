package com.example.gemvault.ui.focus

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionEngine
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.service.AmbientAudioService
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.common.resolveAppDisplayName
import com.example.gemvault.ui.theme.GemVaultModalBottomSheet
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.GemVaultUltraFocusCard
import com.example.gemvault.ui.theme.TABULAR_NUMBERS_FEATURE

/**
 * Full-screen immersive edge-to-edge Active Focus Mode screen over the Aurora backdrop.
 * Bottom navigation is hidden while this screen is active.
 */
@Composable
fun ActiveFocusScreen(
    runtimeState: FocusRuntimeState,
    tags: List<FocusTagEntity>,
    installedApps: List<InstalledAppItem>,
    selectedFocusThemeId: String = UserPreferences.DEFAULT_FOCUS_WALLPAPER_ID,
    selectedAudioId: String,
    audioVolume: Float,
    hasDndPermission: Boolean = false,
    hasDeviceAdmin: Boolean = false,
    hasAccessibility: Boolean = false,
    blockSplitScreen: Boolean = false,
    blockFloatingWindow: Boolean = false,
    studyHomeAllowedPackages: Set<String> = emptySet(),
    onSelectTag: (FocusTagEntity) -> Unit,
    onCreateTag: (String) -> Unit,
    onSelectFocusTheme: (String) -> Unit = {},
    onSelectAudioTrack: (AmbientTrack) -> Unit,
    onAudioVolumeChange: (Float) -> Unit,
    onTogglePause: () -> Unit,
    onTakeBreak: () -> Unit,
    onEndBreak: () -> Unit,
    onStopEarlyOrComplete: (completedNaturally: Boolean) -> Unit,
    onUpdateLiveUltraFocus: (UltraFocusConfig) -> Unit = {},
    onUpdateLiveStudyHomePackages: (Set<String>) -> Unit = {},
    onToggleBlockSplitScreen: (Boolean) -> Unit = {},
    onToggleBlockFloatingWindow: (Boolean) -> Unit = {},
    onToggleYtStudyMode: (Boolean) -> Unit = {},
    onToggleUninstallProtectionPref: (Boolean) -> Unit = {},
    onRequestDndPermission: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onRequestAccessibility: () -> Unit = {},
    onOpenServiceHealth: () -> Unit = {},
    onLaunchAllowedApp: (String) -> Unit = {},
    onUnblockYoutubeComplete: () -> Unit = {}
) {
    val context = LocalContext.current
    var showTagSheet by rememberSaveable { mutableStateOf(false) }
    var showFocusMenuSheet by rememberSaveable { mutableStateOf(false) }
    var showMusicSheet by rememberSaveable { mutableStateOf(false) }
    var showThemesSheet by rememberSaveable { mutableStateOf(false) }
    var showBlockedDrawer by rememberSaveable { mutableStateOf(false) }
    var showUltraFocusSheet by rememberSaveable { mutableStateOf(false) }
    var showEarlyExitSheet by rememberSaveable { mutableStateOf(false) }

    val isStrict = runtimeState.config.ultraFocus.strictMode
    val isStudyHomeEnabled = runtimeState.config.ultraFocus.blockHomeScreen
    var preferTimerHaloView by rememberSaveable(runtimeState.sessionId) { mutableStateOf(false) }
    val showStudyHome = isStudyHomeEnabled && !preferTimerHaloView
    val blockBack = isStrict || isStudyHomeEnabled
    BackHandler(enabled = true) {
        if (!blockBack) {
            showEarlyExitSheet = true
        }
    }

    // Keep focus audio synced across automatic Pomodoro break transitions & pauses
    LaunchedEffect(runtimeState.isPaused, runtimeState.isBreakActive, selectedAudioId) {
        val track = AmbientTrack.fromId(selectedAudioId)
        if (track != AmbientTrack.NONE) {
            if (runtimeState.isPaused || runtimeState.isBreakActive) {
                AmbientAudioService.pause(context)
            } else {
                AmbientAudioService.playTrack(context, selectedAudioId, audioVolume)
            }
        }
    }

    val displayMs = if (runtimeState.config.mode == FocusMode.STOPWATCH && !runtimeState.isBreakActive) {
        runtimeState.phaseElapsedMs
    } else {
        runtimeState.remainingPhaseMs
    }
    val formattedCountdown = FocusSessionEngine.formatImmersionTimer(displayMs)
    val selectedTrack = AmbientTrack.fromId(selectedAudioId)
    val ultraActive = runtimeState.config.ultraFocus.anyEnabled
    val animatedProgress by animateFloatAsState(
        targetValue = runtimeState.progressFraction,
        label = "focusProgressRing"
    )

    val studyAppPackages = remember(
        runtimeState.config.allowedStudyPackages,
        runtimeState.config.ultraFocus.youtubeStudyMode,
        runtimeState.config.blockedPackages
    ) {
        val base = runtimeState.config.allowedStudyPackages.toMutableSet()
        if (runtimeState.config.ultraFocus.youtubeStudyMode &&
            ShortsDetectionRules.YOUTUBE_PACKAGE !in runtimeState.config.blockedPackages
        ) {
            base.add(ShortsDetectionRules.YOUTUBE_PACKAGE)
        }
        base.remove(context.packageName)
        base
    }

    if (showStudyHome) {
        val appByPackage = remember(installedApps) { installedApps.associateBy { it.packageName } }
        val studyApps = remember(studyAppPackages, appByPackage, context) {
            studyAppPackages
                .map { pkg -> pkg to (appByPackage[pkg]?.label ?: resolveAppDisplayName(context, pkg)) }
                .sortedBy { it.second.lowercase() }
        }

        MinimalistStudyHomeContent(
            runtimeState = runtimeState,
            formattedCountdown = formattedCountdown,
            animatedProgress = animatedProgress,
            isStrict = isStrict,
            ultraActive = ultraActive,
            studyApps = studyApps,
            onCloseClick = { showEarlyExitSheet = true },
            onTagClick = { showTagSheet = true },
            onSwitchToTimerView = { preferTimerHaloView = true },
            onLaunchAllowedApp = onLaunchAllowedApp,
            onLaunchDialer = {
                val dialIntent = Intent(Intent.ACTION_DIAL).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(dialIntent) }
            },
            onOpenMenu = { showFocusMenuSheet = true },
            onTogglePause = onTogglePause,
            onTakeBreak = onTakeBreak,
            onEndBreak = onEndBreak,
            onOpenUltraFocus = { showUltraFocusSheet = true }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            // Single Aurora theme backdrop
            FocusThemeBackdrop(
                themeId = selectedFocusThemeId,
                modifier = Modifier.fillMaxSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top bar: minimal Close X (left, hidden when Strict Mode active), centered Tag pill, optional Study Home switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (!isStrict) {
                            Surface(
                                onClick = { showEarlyExitSheet = true },
                                modifier = Modifier.size(42.dp),
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.36f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Close focus",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Centered frosted-glass Subject / Focus Tag pill
                    Surface(
                        onClick = { showTagSheet = true },
                        shape = RoundedCornerShape(100.dp),
                        color = Color.Black.copy(alpha = 0.38f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = runtimeState.config.tagName,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        if (isStudyHomeEnabled) {
                            Surface(
                                onClick = { preferTimerHaloView = false },
                                shape = RoundedCornerShape(100.dp),
                                color = Color.Black.copy(alpha = 0.38f),
                                border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "Study Home",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = GemVaultPalette.AuroraGreen,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                // Centerpiece: calm circular frosted halo with progress arc, mode/round label, 68sp tnum clock, and break pill
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (isStrict) {
                        Surface(
                            shape = RoundedCornerShape(100.dp),
                            color = GemVaultPalette.SegmentedPillFill.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.7f)),
                            modifier = Modifier.padding(bottom = 16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = GemVaultPalette.LeafGreen,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "STRICT MODE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = GemVaultPalette.AuroraGreen,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(304.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF071108).copy(alpha = 0.56f)),
                        contentAlignment = Alignment.Center
                    ) {
                        val ringAccent = when {
                            runtimeState.isBreakActive -> GemVaultPalette.AuroraGreen
                            isStrict -> GemVaultPalette.LeafGreen
                            else -> Color.White
                        }
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val strokeWidth = 2.5.dp.toPx()
                            val inset = strokeWidth / 2f + 1.dp.toPx()
                            val diameter = size.minDimension - inset * 2f
                            drawArc(
                                color = Color.White.copy(alpha = 0.22f),
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                                size = androidx.compose.ui.geometry.Size(diameter, diameter),
                                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                            )
                            if (animatedProgress > 0.002f) {
                                drawArc(
                                    color = ringAccent,
                                    startAngle = -90f,
                                    sweepAngle = 360f * animatedProgress.coerceIn(0f, 1f),
                                    useCenter = false,
                                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                                    size = androidx.compose.ui.geometry.Size(diameter, diameter),
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (runtimeState.isPaused) {
                                    "${runtimeState.modeLabel} · Paused"
                                } else {
                                    runtimeState.modeLabel
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White.copy(alpha = 0.84f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = formattedCountdown,
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 68.sp,
                                    lineHeight = 74.sp,
                                    letterSpacing = (-1.5).sp,
                                    color = Color.White,
                                    fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                                ),
                                maxLines = 1,
                                softWrap = false
                            )

                            Spacer(modifier = Modifier.height(18.dp))

                            if (runtimeState.isBreakActive && !isStrict) {
                                Surface(
                                    onClick = onEndBreak,
                                    shape = RoundedCornerShape(100.dp),
                                    color = GemVaultPalette.SegmentedPillFill.copy(alpha = 0.88f),
                                    border = BorderStroke(1.dp, GemVaultPalette.LeafGreen)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = GemVaultPalette.SegmentedPillText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "End break",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = GemVaultPalette.SegmentedPillText,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else if (runtimeState.canTakeBreak) {
                                Surface(
                                    onClick = onTakeBreak,
                                    shape = RoundedCornerShape(100.dp),
                                    color = Color.White.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Coffee,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Take a break",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom Control Dock:
                // [ ≡ ]   [ Pause / Resume / Strict Mode Locked ]   [ ⚡ ]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Bottom-left circular ≡ menu button
                    Surface(
                        onClick = { showFocusMenuSheet = true },
                        modifier = Modifier.size(54.dp),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.44f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = "Focus menu",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Bottom-center Pause/Resume or Strict Mode Locked pill
                    if (runtimeState.canPause) {
                        Surface(
                            onClick = onTogglePause,
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(100.dp),
                            color = Color(0xFFF2F7F0)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (runtimeState.isPaused) {
                                        Icons.Rounded.PlayArrow
                                    } else {
                                        Icons.Rounded.Pause
                                    },
                                    contentDescription = null,
                                    tint = GemVaultPalette.ObsidianCanvas,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (runtimeState.isPaused) "Resume" else "Pause",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = GemVaultPalette.ObsidianCanvas,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(100.dp),
                            color = Color.Black.copy(alpha = 0.44f),
                            border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = GemVaultPalette.LeafGreen,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Strict Mode Locked",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Bottom-right live Ultra Focus circular button (sleek dark frosted glass + #7ED957 bolt)
                    Surface(
                        onClick = { showUltraFocusSheet = true },
                        modifier = Modifier
                            .size(54.dp)
                            .then(
                                if (ultraActive) {
                                    Modifier.shadow(
                                        elevation = 10.dp,
                                        shape = CircleShape,
                                        ambientColor = GemVaultPalette.LeafGreen,
                                        spotColor = GemVaultPalette.LeafGreen
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                        shape = CircleShape,
                        color = if (ultraActive) {
                            Color(0xFF0E1D0C).copy(alpha = 0.78f)
                        } else {
                            Color.Black.copy(alpha = 0.44f)
                        },
                        border = BorderStroke(
                            width = if (ultraActive) 1.5.dp else 1.dp,
                            color = if (ultraActive) {
                                GemVaultPalette.LeafGreen
                            } else {
                                Color.White.copy(alpha = 0.18f)
                            }
                        )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "Ultra Focus Settings",
                                tint = GemVaultPalette.LeafGreen,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTagSheet) {
        TagPickerSheet(
            tags = tags,
            selectedTagId = runtimeState.config.tagId,
            onSelectTag = {
                onSelectTag(it)
                showTagSheet = false
            },
            onCreateTag = onCreateTag,
            onDismiss = { showTagSheet = false }
        )
    }

    if (showFocusMenuSheet) {
        FocusMenuSheet(
            musicLabel = if (selectedTrack == AmbientTrack.NONE) "Off" else selectedTrack.displayName,
            themeLabel = FocusThemesCatalog.byId(selectedFocusThemeId).title,
            blockedAppsCount = runtimeState.config.blockedPackages.size,
            isStudyHomeEnabled = isStudyHomeEnabled,
            allowedStudyAppsCount = studyAppPackages.size,
            onOpenMusic = {
                showFocusMenuSheet = false
                showMusicSheet = true
            },
            onOpenThemes = {
                showFocusMenuSheet = false
                showThemesSheet = true
            },
            onOpenBlockedApps = {
                showFocusMenuSheet = false
                showBlockedDrawer = true
            },
            onDismiss = { showFocusMenuSheet = false }
        )
    }

    if (showMusicSheet) {
        MusicSheet(
            selectedTrackId = selectedAudioId,
            volume = audioVolume,
            onSelectTrack = onSelectAudioTrack,
            onVolumeChange = onAudioVolumeChange,
            onDismiss = { showMusicSheet = false }
        )
    }

    if (showThemesSheet) {
        ThemesSheet(
            selectedThemeId = selectedFocusThemeId,
            onSelectTheme = onSelectFocusTheme,
            onDismiss = { showThemesSheet = false }
        )
    }

    if (showBlockedDrawer) {
        ActiveBlockedAppsDrawerSheet(
            packages = if (isStudyHomeEnabled) studyAppPackages else runtimeState.config.blockedPackages,
            isStudyHomeEnabled = isStudyHomeEnabled,
            installedApps = installedApps,
            onDismiss = { showBlockedDrawer = false }
        )
    }

    if (showUltraFocusSheet) {
        UltraFocusSheet(
            config = runtimeState.config.ultraFocus,
            hasDndPermission = hasDndPermission,
            hasDeviceAdmin = hasDeviceAdmin,
            hasAccessibility = hasAccessibility,
            blockedPackages = runtimeState.config.blockedPackages,
            installedApps = installedApps,
            studyHomeAllowedPackages = runtimeState.config.allowedStudyPackages,
            onStudyHomeAllowedPackagesChanged = onUpdateLiveStudyHomePackages,
            onUnblockYoutubeComplete = {
                if (!isStrict) {
                    onUnblockYoutubeComplete()
                }
            },
            blockSplitScreen = blockSplitScreen,
            blockFloatingWindow = blockFloatingWindow,
            onBlockSplitScreenChange = onToggleBlockSplitScreen,
            onBlockFloatingWindowChange = onToggleBlockFloatingWindow,
            onToggleYtStudyMode = onToggleYtStudyMode,
            onToggleUninstallProtectionPref = onToggleUninstallProtectionPref,
            onRequestDndPermission = onRequestDndPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestAccessibility = onRequestAccessibility,
            onConfigChange = onUpdateLiveUltraFocus,
            onOpenServiceHealth = {
                showUltraFocusSheet = false
                onOpenServiceHealth()
            },
            lockStrictModeOff = true,
            isStopwatchMode = runtimeState.config.mode == FocusMode.STOPWATCH,
            primaryButtonLabel = "Done",
            onStartFocusNow = { showUltraFocusSheet = false },
            onDismiss = { showUltraFocusSheet = false }
        )
    }

    if (showEarlyExitSheet) {
        EarlyExitFrictionSheet(
            isStopwatch = runtimeState.config.mode == FocusMode.STOPWATCH,
            elapsedMs = runtimeState.totalFocusElapsedMs,
            onOpenUltraFocus = {
                showEarlyExitSheet = false
                showUltraFocusSheet = true
            },
            onStayFocused = { showEarlyExitSheet = false },
            onStopFocusing = {
                showEarlyExitSheet = false
                onStopEarlyOrComplete(runtimeState.config.mode == FocusMode.STOPWATCH)
            }
        )
    }
}

@Composable
private fun MinimalistStudyHomeContent(
    runtimeState: FocusRuntimeState,
    formattedCountdown: String,
    animatedProgress: Float,
    isStrict: Boolean,
    ultraActive: Boolean,
    studyApps: List<Pair<String, String>>,
    onCloseClick: () -> Unit,
    onTagClick: () -> Unit,
    onSwitchToTimerView: () -> Unit,
    onLaunchAllowedApp: (String) -> Unit,
    onLaunchDialer: () -> Unit,
    onOpenMenu: () -> Unit,
    onTogglePause: () -> Unit,
    onTakeBreak: () -> Unit,
    onEndBreak: () -> Unit,
    onOpenUltraFocus: () -> Unit
) {
    val isYtStudyMode = runtimeState.config.ultraFocus.youtubeStudyMode

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to Color(0xFF111C0F),
                    0.34f to Color(0xFF0A0B0A),
                    1.0f to Color(0xFF0A0B0A)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: Close X (left, hidden in Strict Mode), Tag + Strict badge (center), Timer pill (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (!isStrict) {
                        Surface(
                            onClick = onCloseClick,
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = Color(0xFF151815),
                            border = BorderStroke(1.dp, Color(0xFF242824))
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close focus",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Surface(
                        onClick = onTagClick,
                        modifier = Modifier.widthIn(max = 170.dp),
                        shape = RoundedCornerShape(100.dp),
                        color = Color(0xFF151815),
                        border = BorderStroke(1.dp, Color(0xFF242824))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = runtimeState.config.tagName,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    if (isStrict) {
                        Surface(
                            shape = RoundedCornerShape(100.dp),
                            color = GemVaultPalette.SegmentedPillFill.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = GemVaultPalette.LeafGreen,
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "STRICT MODE",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = GemVaultPalette.AuroraGreen,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Surface(
                        onClick = onSwitchToTimerView,
                        shape = RoundedCornerShape(100.dp),
                        color = Color(0xFF151815),
                        border = BorderStroke(1.dp, Color(0xFF242824))
                    ) {
                        Text(
                            text = "Timer",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.86f),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Compact Hero Countdown Header
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (runtimeState.isPaused) {
                        "${runtimeState.modeLabel} · Paused"
                    } else {
                        runtimeState.modeLabel
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = formattedCountdown,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 46.sp,
                        lineHeight = 52.sp,
                        letterSpacing = (-1.0).sp,
                        color = Color.White,
                        fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                    ),
                    maxLines = 1,
                    softWrap = false
                )

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(Color(0xFF1D241D))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedProgress.coerceIn(0.01f, 1f))
                            .clip(RoundedCornerShape(100.dp))
                            .background(
                                if (runtimeState.isBreakActive) {
                                    GemVaultPalette.AuroraGreen
                                } else {
                                    GemVaultPalette.LeafGreen
                                }
                            )
                    )
                }

                if (runtimeState.isBreakActive && !isStrict) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        onClick = onEndBreak,
                        shape = RoundedCornerShape(100.dp),
                        color = GemVaultPalette.SegmentedPillFill.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, GemVaultPalette.LeafGreen)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = GemVaultPalette.SegmentedPillText,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "End break",
                                style = MaterialTheme.typography.labelMedium,
                                color = GemVaultPalette.SegmentedPillText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else if (runtimeState.canTakeBreak) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        onClick = onTakeBreak,
                        shape = RoundedCornerShape(100.dp),
                        color = Color(0xFF151815),
                        border = BorderStroke(1.dp, Color(0xFF262A26))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Coffee,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Take a break",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Middle-to-Lower Thumb Zone — Allowed Study Apps List (dumb-phone / OLED minimalism)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Text(
                    text = "STUDY APPS",
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                        color = Color(0xFF6E776E)
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                )

                if (studyApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Zero distractions — pure offline study",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF6E776E),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF121412),
                        border = BorderStroke(1.dp, Color(0xFF1D211D))
                    ) {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            itemsIndexed(studyApps, key = { _, item -> item.first }) { index, (pkg, label) ->
                                val isYtRow = pkg == ShortsDetectionRules.YOUTUBE_PACKAGE && isYtStudyMode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clickable { onLaunchAllowedApp(pkg) }
                                        .padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isYtRow) {
                                                    GemVaultPalette.LeafGreen.copy(alpha = 0.85f)
                                                } else {
                                                    Color(0xFF6E776E)
                                                }
                                            )
                                    )
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Text(
                                        text = label,
                                        style = TextStyle(
                                            fontFamily = FontFamily.SansSerif,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isYtRow) {
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Surface(
                                            shape = RoundedCornerShape(100.dp),
                                            color = Color(0xFF182A14),
                                            border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.45f))
                                        ) {
                                            Text(
                                                text = "Study Mode",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = GemVaultPalette.AuroraGreen,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowOutward,
                                        contentDescription = "Open $label",
                                        tint = Color(0xFF6E776E),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (index < studyApps.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 18.dp),
                                        thickness = 1.dp,
                                        color = Color(0xFF1A1D1A)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom Dock: [ ≡ ] [ Pause/Strict ] [ Dialer ] [ ⚡ ]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onOpenMenu,
                    modifier = Modifier.size(54.dp),
                    shape = CircleShape,
                    color = Color(0xFF151815),
                    border = BorderStroke(1.dp, Color(0xFF242824))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "Focus menu",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                if (runtimeState.canPause) {
                    Surface(
                        onClick = onTogglePause,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(100.dp),
                        color = Color(0xFFF2F7F0)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (runtimeState.isPaused) {
                                    Icons.Rounded.PlayArrow
                                } else {
                                    Icons.Rounded.Pause
                                },
                                contentDescription = null,
                                tint = GemVaultPalette.ObsidianCanvas,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (runtimeState.isPaused) "Resume" else "Pause",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = GemVaultPalette.ObsidianCanvas,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(100.dp),
                        color = Color(0xFF151815),
                        border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = GemVaultPalette.LeafGreen,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Strict Locked",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Phone Dialer quick-launch button
                Surface(
                    onClick = onLaunchDialer,
                    modifier = Modifier.size(54.dp),
                    shape = CircleShape,
                    color = Color(0xFF151815),
                    border = BorderStroke(1.dp, Color(0xFF242824))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Call,
                            contentDescription = "Phone Dialer",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                // Bottom-right Ultra Focus button
                Surface(
                    onClick = onOpenUltraFocus,
                    modifier = Modifier
                        .size(54.dp)
                        .then(
                            if (ultraActive) {
                                Modifier.shadow(
                                    elevation = 10.dp,
                                    shape = CircleShape,
                                    ambientColor = GemVaultPalette.LeafGreen,
                                    spotColor = GemVaultPalette.LeafGreen
                                )
                            } else {
                                Modifier
                            }
                        ),
                    shape = CircleShape,
                    color = if (ultraActive) {
                        Color(0xFF0E1D0C).copy(alpha = 0.78f)
                    } else {
                        Color(0xFF151815)
                    },
                    border = BorderStroke(
                        width = if (ultraActive) 1.5.dp else 1.dp,
                        color = if (ultraActive) {
                            GemVaultPalette.LeafGreen
                        } else {
                            Color(0xFF242824)
                        }
                    )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Ultra Focus Settings",
                            tint = GemVaultPalette.LeafGreen,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusMenuSheet(
    musicLabel: String,
    themeLabel: String,
    blockedAppsCount: Int,
    isStudyHomeEnabled: Boolean = false,
    allowedStudyAppsCount: Int = 0,
    onOpenMusic: () -> Unit,
    onOpenThemes: () -> Unit,
    onOpenBlockedApps: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Row 1: Music
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenMusic)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = if (musicLabel != "Off") GemVaultPalette.LeafGreen else colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Music",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = musicLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (musicLabel != "Off") GemVaultPalette.LeafGreen else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 1.dp,
                        color = colors.cardBorder
                    )

                    // Row 2: Focus Theme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenThemes)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Focus Theme",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = themeLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 1.dp,
                        color = colors.cardBorder
                    )

                    // Row 3: Blocked Apps / Allowed Study Apps
                    val rowCount = if (isStudyHomeEnabled) allowedStudyAppsCount else blockedAppsCount
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenBlockedApps)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = if (isStudyHomeEnabled) "Allowed Study Apps" else "Blocked Apps",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$rowCount ${if (rowCount == 1) "App" else "Apps"}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EarlyExitFrictionSheet(
    isStopwatch: Boolean,
    elapsedMs: Long,
    onOpenUltraFocus: () -> Unit = {},
    onStayFocused: () -> Unit,
    onStopFocusing: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val willDiscard = elapsedMs <= FocusSessionEngine.MIN_PERSIST_DURATION_MS

    GemVaultModalBottomSheet(onDismissRequest = onStayFocused) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Giving up early?",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary
            )

            if (!isStopwatch) {
                GemVaultUltraFocusCard(
                    title = "Try Strict mode >",
                    subtitle = "No cheating till timer ends. Lock pauses and early quits on your next session.",
                    onClick = onOpenUltraFocus
                )
            }

            if (willDiscard) {
                Text(
                    text = "Sessions stopped under 60 seconds won't be saved to your Focus Log.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            } else if (isStopwatch) {
                Text(
                    text = "Stopping now will save ${FocusSessionEngine.formatImmersionTimer(elapsedMs)} to your daily focus ring.",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.primaryAccentBright
                )
            }

            GemVaultPrimaryPillButton(
                text = "Stay focused",
                onClick = onStayFocused,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedButton(
                onClick = onStopFocusing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(100.dp),
                border = BorderStroke(1.dp, GemVaultPalette.StrictCrimson.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GemVaultPalette.StrictCrimson
                )
            ) {
                Text(
                    text = "Stop focusing",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TagPickerSheet(
    tags: List<FocusTagEntity>,
    selectedTagId: Long,
    onSelectTag: (FocusTagEntity) -> Unit,
    onCreateTag: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    var newTagName by rememberSaveable { mutableStateOf("") }

    GemVaultModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Subject Tag",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tags.forEach { tag ->
                    val selected = tag.id == selectedTagId
                    Surface(
                        onClick = { onSelectTag(tag) },
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) GemVaultPalette.LeafGreen else colors.cardBorder
                        )
                    ) {
                        Text(
                            text = tag.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.segmentedSelectedText else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newTagName,
                    onValueChange = { newTagName = it },
                    placeholder = { Text("Add subject tag") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GemVaultPalette.LeafGreen,
                        unfocusedBorderColor = colors.cardBorder,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    )
                )
                Button(
                    onClick = {
                        val trimmed = newTagName.trim()
                        if (trimmed.isNotEmpty()) {
                            onCreateTag(trimmed)
                            newTagName = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.actionCircleFill,
                        contentColor = colors.actionCircleIcon
                    ),
                    modifier = Modifier.height(54.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add tag")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActiveBlockedAppsDrawerSheet(
    packages: Set<String>,
    isStudyHomeEnabled: Boolean,
    installedApps: List<InstalledAppItem>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appByPackage = remember(installedApps) { installedApps.associateBy { it.packageName } }
    val drawerItems = remember(packages, appByPackage, context) {
        packages
            .map { pkg ->
                pkg to (appByPackage[pkg]?.label ?: resolveAppDisplayName(context, pkg))
            }
            .sortedBy { it.second.lowercase() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (isStudyHomeEnabled) "Allowed Study Apps" else "Blocked Apps",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            if (drawerItems.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Text(
                        text = if (isStudyHomeEnabled) {
                            "No allowed study apps configured for this session."
                        } else {
                            "No apps blocked for this session."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp)
                    )
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                    ) {
                        itemsIndexed(drawerItems, key = { _, item -> item.first }) { index, (pkg, label) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIconBadge(
                                    packageName = pkg,
                                    fallbackLabel = label,
                                    size = 40.dp
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                )
                                Icon(
                                    imageVector = if (isStudyHomeEnabled) {
                                        Icons.Rounded.ArrowOutward
                                    } else {
                                        Icons.Rounded.Lock
                                    },
                                    contentDescription = if (isStudyHomeEnabled) "Allowed" else "Blocked",
                                    tint = if (isStudyHomeEnabled) GemVaultPalette.LeafGreen else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (index < drawerItems.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 1.dp,
                                    color = colors.cardBorder
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
