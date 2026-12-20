package com.example.gemvault.ui.common

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultTheme
import java.util.Locale

private val LeafGreenTrack = Color(0xFF7ED957)
private val LeafGreenThumb = Color(0xFF0E2609)

private enum class AppPickerCategory(val title: String) {
    DISTRACTING("Distracting"),
    SOCIAL("Social"),
    GAMES("Games"),
    OTHER("Other")
}

private val SOCIAL_KEYWORDS = listOf(
    "instagram", "facebook", "katana", "orca", "snapchat",
    "twitter", "reddit", "discord", "whatsapp", "telegram",
    "threads", "linkedin", "pinterest", "signal"
)

private val GAME_KEYWORDS = listOf(
    "game", "chess", "lichess", "pubg", "freefire",
    "supercell", "clash", "roblox", "minecraft", "ludo", "candycrush"
)

/**
 * Unified "Select Apps to Block" modal bottom sheet shared across Focus sessions,
 * Schedules, and App Limits. Supports real-time search, a selected-app chip tray with
 * one-tap removal, granular YouTube and Browser rule cards, and categorized app toggles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectAppsToBlockSheet(
    installedApps: List<InstalledAppItem>,
    selectedPackages: Set<String>,
    appCategories: Map<String, AppCategoryEntity> = emptyMap(),
    ytShortsEnabled: Boolean = true,
    ytHomeFeedEnabled: Boolean = false,
    ytStudyModeEnabled: Boolean = false,
    adultFilterEnabled: Boolean = false,
    browserStudyModeEnabled: Boolean = false,
    onToggleYtShorts: ((Boolean) -> Unit)? = null,
    onToggleYtHomeFeed: ((Boolean) -> Unit)? = null,
    onToggleYtStudyMode: ((Boolean) -> Unit)? = null,
    onToggleAdultFilter: ((Boolean) -> Unit)? = null,
    onToggleBrowserStudyMode: ((Boolean) -> Unit)? = null,
    onSelectionChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val expandedCategories = remember {
        mutableStateMapOf(
            AppPickerCategory.DISTRACTING to true,
            AppPickerCategory.SOCIAL to true,
            AppPickerCategory.GAMES to true,
            AppPickerCategory.OTHER to false
        )
    }

    val browserPackagePool = remember { ExternalDetectionRules.DEFAULT_BROWSER_URL_BAR_IDS.keys }
    val installedBrowserPackages = remember(installedApps, browserPackagePool) {
        installedApps
            .map { it.packageName }
            .filter { it in browserPackagePool }
    }
    val primaryBrowserPkg = installedBrowserPackages.firstOrNull()

    val appByPackage = remember(installedApps) {
        installedApps.associateBy { it.packageName }
    }

    var categoryByPackage by remember { mutableStateOf<Map<String, AppPickerCategory>>(emptyMap()) }
    LaunchedEffect(installedApps, appCategories, context) {
        val appContext = context.applicationContext
        categoryByPackage = withContext(Dispatchers.IO) {
            installedApps.associate { app ->
                app.packageName to classifyPickerCategory(appContext, app, appCategories[app.packageName])
            }
        }
    }

    val q = searchQuery.trim().lowercase(Locale.ROOT)
    val showYouTubeCard = q.isEmpty() || "youtube".contains(q) || "shorts".contains(q)
    val showBrowserCard = installedBrowserPackages.isNotEmpty() && (
        q.isEmpty() || "browser".contains(q) || "chrome".contains(q) ||
            "web".contains(q) || "gemini".contains(q) ||
            installedBrowserPackages.any { pkg ->
                val label = appByPackage[pkg]?.label ?: resolveAppDisplayName(context, pkg)
                label.lowercase(Locale.ROOT).contains(q)
            }
        )

    val categorizedApps = remember(installedApps, appCategories, q, browserPackagePool, categoryByPackage) {
        val grouped = linkedMapOf<AppPickerCategory, MutableList<InstalledAppItem>>(
            AppPickerCategory.DISTRACTING to mutableListOf(),
            AppPickerCategory.SOCIAL to mutableListOf(),
            AppPickerCategory.GAMES to mutableListOf(),
            AppPickerCategory.OTHER to mutableListOf()
        )
        installedApps.forEach { app ->
            val pkg = app.packageName
            if (pkg == ShortsDetectionRules.YOUTUBE_PACKAGE || pkg in browserPackagePool) {
                return@forEach
            }
            if (AppCategoryClassifier.isAlwaysAllowed(pkg, appCategories[pkg])) {
                return@forEach
            }
            if (q.isNotEmpty() &&
                !app.label.lowercase(Locale.ROOT).contains(q) &&
                !pkg.lowercase(Locale.ROOT).contains(q)
            ) {
                return@forEach
            }
            val category = categoryByPackage[pkg] ?: AppPickerCategory.OTHER
            grouped[category]?.add(app)
        }
        grouped.filterValues { it.isNotEmpty() }
    }

    val selectedTrayItems = remember(selectedPackages, appByPackage, context) {
        selectedPackages.sortedWith(
            compareBy<String> { pkg ->
                when {
                    pkg == ShortsDetectionRules.YOUTUBE_PACKAGE -> 0
                    pkg in browserPackagePool -> 1
                    else -> 2
                }
            }.thenBy { pkg ->
                (appByPackage[pkg]?.label ?: resolveAppDisplayName(context, pkg)).lowercase(Locale.ROOT)
            }
        )
    }

    val ytSelected = ShortsDetectionRules.YOUTUBE_PACKAGE in selectedPackages
    val anyBrowserSelected = installedBrowserPackages.any { it in selectedPackages }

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
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp)
        ) {
            // Header row: Bold "Select Apps to Block" left + "X" dismiss right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Select Apps to Block",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Rounded search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "Search apps",
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textMuted
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.cardSurface,
                    unfocusedContainerColor = colors.cardSurface,
                    focusedBorderColor = colors.primaryAccent.copy(alpha = 0.65f),
                    unfocusedBorderColor = colors.cardBorder,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                )
            )

            // Horizontal Selected Apps Tray with compact circular "X" badge overlays
            if (selectedTrayItems.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(end = 4.dp)
                ) {
                    items(selectedTrayItems, key = { it }) { pkg ->
                        val label = appByPackage[pkg]?.label ?: resolveAppDisplayName(context, pkg)
                        SelectedAppTrayItem(
                            packageName = pkg,
                            label = label,
                            onRemove = { onSelectionChanged(selectedPackages - pkg) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                // Special Granular Card 1: YouTube
                if (showYouTubeCard) {
                    item(key = "granular_youtube") {
                        GranularYouTubeCard(
                            youtubeBlocked = ytSelected,
                            blockShorts = ytShortsEnabled,
                            blockHomepage = ytHomeFeedEnabled,
                            studyMode = ytStudyModeEnabled,
                            onToggleComplete = { checked ->
                                val next = if (checked) {
                                    selectedPackages + ShortsDetectionRules.YOUTUBE_PACKAGE
                                } else {
                                    selectedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
                                }
                                if (checked && ytStudyModeEnabled) {
                                    onToggleYtStudyMode?.invoke(false)
                                }
                                onSelectionChanged(next)
                            },
                            onToggleShorts = onToggleYtShorts,
                            onToggleHomepage = onToggleYtHomeFeed,
                            onToggleStudyMode = onToggleYtStudyMode
                        )
                    }
                }

                // Special Granular Card 2: Browser apps
                if (showBrowserCard && primaryBrowserPkg != null) {
                    item(key = "granular_browser") {
                        GranularBrowserAppsCard(
                            browserIconPackage = primaryBrowserPkg,
                            browserBlocked = anyBrowserSelected,
                            blockAdultContent = adultFilterEnabled,
                            studyMode = browserStudyModeEnabled,
                            onToggleComplete = { checked ->
                                val next = if (checked) {
                                    selectedPackages + installedBrowserPackages
                                } else {
                                    selectedPackages - browserPackagePool
                                }
                                onSelectionChanged(next)
                            },
                            onToggleAdultContent = onToggleAdultFilter,
                            onToggleStudyMode = onToggleBrowserStudyMode
                        )
                    }
                }

                // Categorized Installed Apps List
                categorizedApps.forEach { (category, appsInCategory) ->
                    item(key = "cat_${category.name}") {
                        val isExpanded = if (q.isNotEmpty()) {
                            true
                        } else {
                            expandedCategories[category] ?: true
                        }
                        val allCategorySelected = appsInCategory.isNotEmpty() &&
                            appsInCategory.all { it.packageName in selectedPackages }

                        CategoryAppsCard(
                            title = category.title,
                            apps = appsInCategory,
                            selectedPackages = selectedPackages,
                            isExpanded = isExpanded,
                            allSelected = allCategorySelected,
                            onToggleExpand = {
                                expandedCategories[category] = !isExpanded
                            },
                            onToggleCategory = { checked ->
                                val pkgs = appsInCategory.map { it.packageName }.toSet()
                                val next = if (checked) {
                                    selectedPackages + pkgs
                                } else {
                                    selectedPackages - pkgs
                                }
                                onSelectionChanged(next)
                            },
                            onToggleApp = { pkg, checked ->
                                val next = if (checked) {
                                    selectedPackages + pkg
                                } else {
                                    selectedPackages - pkg
                                }
                                onSelectionChanged(next)
                            }
                        )
                    }
                }

                if (!showYouTubeCard && !showBrowserCard && categorizedApps.isEmpty()) {
                    item(key = "empty_search") {
                        GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No matching apps found",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedAppTrayItem(
    packageName: String,
    label: String,
    onRemove: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Box(
        modifier = Modifier
            .size(54.dp)
            .clickable(onClick = onRemove)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(46.dp)
                .clip(CircleShape)
        ) {
            AppIconBadge(
                packageName = packageName,
                fallbackLabel = label,
                size = 46.dp
            )
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(19.dp),
            shape = CircleShape,
            color = colors.elevatedSheet,
            border = BorderStroke(1.dp, colors.cardBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove $label",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

@Composable
private fun GranularYouTubeCard(
    youtubeBlocked: Boolean,
    blockShorts: Boolean,
    blockHomepage: Boolean,
    studyMode: Boolean,
    onToggleComplete: (Boolean) -> Unit,
    onToggleShorts: ((Boolean) -> Unit)?,
    onToggleHomepage: ((Boolean) -> Unit)?,
    onToggleStudyMode: ((Boolean) -> Unit)?
) {
    val colors = GemVaultTheme.colors
    var expanded by rememberSaveable { mutableStateOf(true) }

    GemVaultCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
            ) {
                AppIconBadge(
                    packageName = ShortsDetectionRules.YOUTUBE_PACKAGE,
                    fallbackLabel = "YouTube",
                    size = 40.dp
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Text(
                    text = "YouTube",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Blocked completely",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LeafGreenSwitch(
                checked = youtubeBlocked,
                onCheckedChange = onToggleComplete
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GranularSubOptionRow(
                    icon = Icons.Rounded.Bolt,
                    label = "Block Shorts",
                    subtitle = null,
                    checked = blockShorts,
                    enabled = onToggleShorts != null,
                    onCheckedChange = { onToggleShorts?.invoke(it) }
                )
                GranularSubOptionRow(
                    icon = Icons.Rounded.Home,
                    label = "Block homepage",
                    subtitle = null,
                    checked = blockHomepage,
                    enabled = onToggleHomepage != null,
                    onCheckedChange = { onToggleHomepage?.invoke(it) }
                )
                GranularSubOptionRow(
                    icon = Icons.Rounded.PlayCircle,
                    label = "Study Mode",
                    subtitle = if (youtubeBlocked) {
                        "Unavailable while YouTube is completely blocked"
                    } else {
                        "Allows approved educational channels while blocking distracting feeds"
                    },
                    checked = if (youtubeBlocked) false else studyMode,
                    enabled = !youtubeBlocked && onToggleStudyMode != null,
                    onCheckedChange = { onToggleStudyMode?.invoke(it) }
                )
            }
        }
    }
}

@Composable
private fun GranularBrowserAppsCard(
    browserIconPackage: String,
    browserBlocked: Boolean,
    blockAdultContent: Boolean,
    studyMode: Boolean,
    onToggleComplete: (Boolean) -> Unit,
    onToggleAdultContent: ((Boolean) -> Unit)?,
    onToggleStudyMode: ((Boolean) -> Unit)?
) {
    val colors = GemVaultTheme.colors
    var expanded by rememberSaveable { mutableStateOf(true) }

    GemVaultCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
            ) {
                AppIconBadge(
                    packageName = browserIconPackage,
                    fallbackLabel = "Browser",
                    size = 40.dp
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Text(
                    text = "Browser apps",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Blocked completely",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LeafGreenSwitch(
                checked = browserBlocked,
                onCheckedChange = onToggleComplete
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GranularSubOptionRow(
                    icon = Icons.Rounded.VisibilityOff,
                    label = "Block adult content",
                    subtitle = null,
                    checked = blockAdultContent,
                    enabled = onToggleAdultContent != null,
                    onCheckedChange = { onToggleAdultContent?.invoke(it) }
                )
                GranularSubOptionRow(
                    icon = Icons.Rounded.Public,
                    label = "Study Mode",
                    subtitle = "Blocks distracting websites while keeping study tools like Google Gemini accessible",
                    checked = studyMode,
                    enabled = onToggleStudyMode != null,
                    onCheckedChange = { onToggleStudyMode?.invoke(it) }
                )
            }
        }
    }
}

@Composable
private fun GranularSubOptionRow(
    icon: ImageVector,
    label: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) LeafGreenTrack else colors.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }
        LeafGreenSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun CategoryAppsCard(
    title: String,
    apps: List<InstalledAppItem>,
    selectedPackages: Set<String>,
    isExpanded: Boolean,
    allSelected: Boolean,
    onToggleExpand: () -> Unit,
    onToggleCategory: (Boolean) -> Unit,
    onToggleApp: (String, Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isExpanded) {
                    Icons.Rounded.KeyboardArrowDown
                } else {
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight
                },
                contentDescription = if (isExpanded) "Collapse $title" else "Expand $title",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            )
            LeafGreenSwitch(
                checked = allSelected,
                onCheckedChange = onToggleCategory
            )
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                apps.forEachIndexed { idx, app ->
                    val checked = app.packageName in selectedPackages
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleApp(app.packageName, !checked) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                        ) {
                            AppIconBadge(
                                packageName = app.packageName,
                                fallbackLabel = app.label,
                                size = 38.dp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = app.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        LeafGreenSwitch(
                            checked = checked,
                            onCheckedChange = { onToggleApp(app.packageName, it) }
                        )
                    }
                    if (idx < apps.lastIndex) {
                        HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.55f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LeafGreenSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = GemVaultTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = LeafGreenThumb,
            checkedTrackColor = LeafGreenTrack,
            checkedBorderColor = LeafGreenTrack,
            uncheckedThumbColor = colors.textSecondary,
            uncheckedTrackColor = colors.ringTrack,
            uncheckedBorderColor = colors.cardBorder,
            disabledCheckedThumbColor = LeafGreenThumb.copy(alpha = 0.6f),
            disabledCheckedTrackColor = LeafGreenTrack.copy(alpha = 0.45f),
            disabledUncheckedThumbColor = colors.textMuted,
            disabledUncheckedTrackColor = colors.elevatedSheet
        )
    )
}

private fun classifyPickerCategory(
    context: Context,
    app: InstalledAppItem,
    dbCategory: AppCategoryEntity?
): AppPickerCategory {
    val lowerPkg = app.packageName.lowercase(Locale.ROOT)
    val lowerLabel = app.label.lowercase(Locale.ROOT)

    val appCategory = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getApplicationInfo(
                app.packageName,
                PackageManager.ApplicationInfoFlags.of(0)
            ).category
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(app.packageName, 0).category
        }
    }.getOrNull()

    if (GAME_KEYWORDS.any { lowerPkg.contains(it) || lowerLabel.contains(it) } ||
        appCategory == ApplicationInfo.CATEGORY_GAME
    ) {
        return AppPickerCategory.GAMES
    }

    if (SOCIAL_KEYWORDS.any { lowerPkg.contains(it) || lowerLabel.contains(it) } ||
        appCategory == ApplicationInfo.CATEGORY_SOCIAL
    ) {
        return AppPickerCategory.SOCIAL
    }

    val bucket = dbCategory?.bucket ?: AppCategoryClassifier.resolveBucket(
        app.packageName,
        emptyMap(),
        context
    )
    if (bucket == AppBucket.DISTRACTING || app.isCommonDistraction) {
        return AppPickerCategory.DISTRACTING
    }

    return AppPickerCategory.OTHER
}
