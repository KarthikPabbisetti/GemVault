package com.example.gemvault.ui.blocks

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.ui.theme.GemVaultTheme
import org.json.JSONArray

/**
 * In-app YouTube Study WebView loading `m.youtube.com` with injected CSS/JS to remove Shorts
 * tabs/shelves, optionally gate algorithmic Home recommendations, and enforce [whitelistedChannels]
 * on watch pages.
 */
private val YOUTUBE_STUDY_HOSTS = setOf(
    "m.youtube.com",
    "www.youtube.com",
    "youtube.com",
    "youtu.be"
)

private val ALLOWED_STUDY_HOSTS = YOUTUBE_STUDY_HOSTS + "accounts.google.com"

private fun isAllowedStudyUri(uri: Uri?): Boolean {
    if (uri == null) return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host in ALLOWED_STUDY_HOSTS
}

private fun isYouTubeStudyUri(uri: Uri?): Boolean {
    if (uri == null) return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host in YOUTUBE_STUDY_HOSTS
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeStudyWebViewDialog(
    whitelistedChannels: List<YtChannelWhitelistEntity>,
    blockHomeFeed: Boolean,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var bannerMessage by remember { mutableStateOf<String?>(null) }
    val normalizedKeysJson = remember(whitelistedChannels) {
        JSONArray(
            whitelistedChannels.map { it.normalizedKey }.filter { it.isNotBlank() }
        ).toString()
    }
    val latestKeysJson by rememberUpdatedState(normalizedKeysJson)
    val latestBlockHomeFeed by rememberUpdatedState(blockHomeFeed)

    LaunchedEffect(webViewRef, normalizedKeysJson, blockHomeFeed) {
        val view = webViewRef ?: return@LaunchedEffect
        val currentUri = view.url?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (isYouTubeStudyUri(currentUri)) {
            view.evaluateJavascript(
                buildStudyInjectionScript(latestKeysJson, latestBlockHomeFeed),
                null
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                onPause()
                removeAllViews()
                destroy()
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.cardSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(onClick = {
                        val wv = webViewRef
                        if (wv != null && wv.canGoBack()) {
                            wv.goBack()
                        } else {
                            onDismiss()
                        }
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.School,
                        contentDescription = null,
                        tint = colors.primaryAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "YouTube Study Player",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${whitelistedChannels.size} approved channel(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close study player",
                        tint = colors.textPrimary
                    )
                }
            }

            if (bannerMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.warningAmber.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, colors.warningAmber)
                ) {
                    Text(
                        text = bannerMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mediaPlaybackRequiresUserGesture = false
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val uri = request?.url ?: return true
                                    if (!isAllowedStudyUri(uri)) {
                                        bannerMessage = "External links are blocked inside Study Player."
                                        view?.loadUrl("https://m.youtube.com")
                                        return true
                                    }
                                    if (isYouTubeStudyUri(uri) &&
                                        uri.path?.startsWith("/shorts", ignoreCase = true) == true
                                    ) {
                                        bannerMessage = "Shorts are disabled inside Study Player."
                                        view?.loadUrl("https://m.youtube.com/results?search_query=study")
                                        return true
                                    }
                                    bannerMessage = null
                                    return false
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?
                                ) {
                                    val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                    if (!isAllowedStudyUri(uri)) {
                                        view?.stopLoading()
                                        bannerMessage = "External links are blocked inside Study Player."
                                        view?.loadUrl("https://m.youtube.com")
                                        return
                                    }
                                    if (isYouTubeStudyUri(uri) &&
                                        uri?.path?.startsWith("/shorts", ignoreCase = true) == true
                                    ) {
                                        view?.stopLoading()
                                        bannerMessage = "Shorts are disabled inside Study Player."
                                        view?.loadUrl("https://m.youtube.com/results?search_query=study")
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                    if (isYouTubeStudyUri(uri)) {
                                        view?.evaluateJavascript(
                                            buildStudyInjectionScript(latestKeysJson, latestBlockHomeFeed),
                                            null
                                        )
                                    }
                                }
                            }
                            loadUrl("https://m.youtube.com")
                            webViewRef = this
                        }
                    },
                    update = { _ -> }
                )
            }
        }
    }
}

internal fun buildStudyInjectionScript(
    whitelistedKeysJson: String,
    blockHomeFeed: Boolean
): String {
    return """
        (function() {
            var styleId = 'gemvault-study-css';
            var styleParent = document.head || document.documentElement;
            if (styleParent && !document.getElementById(styleId)) {
                var style = document.createElement('style');
                style.id = styleId;
                style.innerHTML = [
                    'ytm-reel-shelf-renderer, [is-shorts], ytm-shorts-lockup-view-model,',
                    'a[href*="/shorts/"], ytm-pivot-bar-item-renderer:has(a[href*="/shorts"]) { display: none !important; }'
                ].join(' ');
                styleParent.appendChild(style);
            }
            window.__gemvaultWhitelist = $whitelistedKeysJson;
            window.__gemvaultBlockHome = $blockHomeFeed;
            function normalizeKey(s) {
                return (s || '').toLowerCase().replace(/^@/, '').replace(/[^a-z0-9]/g, '');
            }
            function clearChannelLock() {
                var existing = document.getElementById('gemvault-channel-lock');
                if (existing) existing.remove();
            }
            function showChannelLock(heading, message) {
                document.querySelectorAll('video').forEach(function(v) { v.pause(); });
                var container = document.body || document.documentElement;
                if (container && !document.getElementById('gemvault-channel-lock')) {
                    var banner = document.createElement('div');
                    banner.id = 'gemvault-channel-lock';
                    banner.style.cssText = 'position:fixed;inset:56px 0 0 0;z-index:99999;background:#0A0B0A;color:#fff;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:24px;text-align:center;font-family:sans-serif;';
                    banner.innerHTML = '<h2 style="margin:0 0 8px;">' + heading + '</h2><p style="color:#9DA89D;max-width:320px;">' + message + '</p>';
                    container.appendChild(banner);
                }
            }
            function enforce() {
                var whitelist = window.__gemvaultWhitelist || [];
                var blockHome = Boolean(window.__gemvaultBlockHome);
                if (location.pathname.indexOf('/shorts') === 0) {
                    location.replace('https://m.youtube.com/results?search_query=study');
                    return;
                }
                var navItems = document.querySelectorAll('ytm-pivot-bar-item-renderer');
                navItems.forEach(function(item) {
                    if ((item.innerText || '').toLowerCase().indexOf('shorts') >= 0) {
                        item.style.display = 'none';
                    }
                });
                var browseNodes = document.querySelectorAll('ytm-browse ytm-section-list-renderer');
                browseNodes.forEach(function(browse) {
                    if (blockHome && location.pathname === '/') {
                        browse.style.display = 'none';
                    } else {
                        browse.style.display = '';
                    }
                });
                if (location.pathname.indexOf('/watch') !== 0) {
                    clearChannelLock();
                    return;
                }
                if (whitelist.length === 0) {
                    showChannelLock('No Study Channels Approved', 'Add approved study channels in Blocks -> YouTube Study Mode.');
                    return;
                }
                var ownerSection = document.querySelector('ytm-slim-owner-renderer');
                var nameEl = document.querySelector('ytm-slim-owner-renderer .slim-owner-channel-name, ytm-channel-name');
                var handleLink = ownerSection
                    ? ownerSection.querySelector('a[href*="/@"]')
                    : document.querySelector('ytm-slim-owner-renderer a[href*="/@"], a[href*="/@"]');
                var nameKey = normalizeKey(nameEl ? (nameEl.innerText || nameEl.textContent || '') : '');
                var handleRaw = '';
                if (handleLink) {
                    var href = handleLink.getAttribute('href') || '';
                    var atIdx = href.indexOf('/@');
                    if (atIdx >= 0) {
                        handleRaw = href.substring(atIdx + 2).split(/[/?#]/)[0];
                    }
                }
                var handleKey = normalizeKey(handleRaw);
                if (!nameKey && !handleKey) {
                    showChannelLock('Verifying Study Channel...', 'Checking channel details. Only whitelisted study channels are allowed.');
                    return;
                }
                var isMatched = (nameKey && whitelist.indexOf(nameKey) >= 0) ||
                    (handleKey && whitelist.indexOf(handleKey) >= 0);
                if (isMatched) {
                    clearChannelLock();
                } else {
                    showChannelLock('Channel Blocked in Study Mode', 'Only whitelisted study channels are allowed right now.');
                }
            }
            window.__gemvaultEnforce = enforce;
            enforce();
            if (!window.__gemvaultObserver) {
                window.__gemvaultThrottleTimer = null;
                window.__gemvaultObserver = new MutationObserver(function() {
                    if (window.__gemvaultThrottleTimer) return;
                    window.__gemvaultThrottleTimer = setTimeout(function() {
                        window.__gemvaultThrottleTimer = null;
                        if (typeof window.__gemvaultEnforce === 'function') {
                            window.__gemvaultEnforce();
                        }
                    }, 150);
                });
                window.__gemvaultObserver.observe(document.documentElement, { childList: true, subtree: true });
            }
        })();
    """.trimIndent()
}
