package com.motarjama.cinema.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.motarjama.cinema.browser.AdBlocker
import com.motarjama.cinema.ui.theme.CinemaBg
import com.motarjama.cinema.ui.theme.CinemaBorder
import com.motarjama.cinema.ui.theme.CinemaCyan
import com.motarjama.cinema.ui.theme.CinemaEmerald
import com.motarjama.cinema.ui.theme.CinemaMuted
import com.motarjama.cinema.ui.theme.CinemaSurface
import com.motarjama.cinema.ui.theme.CinemaSurfaceHigh
import com.motarjama.cinema.ui.theme.CinemaText
import com.motarjama.cinema.ui.theme.CinemaYellow

data class DetectedMedia(
    val url: String,
    val type: String, // "HLS" or "MP4"
    val label: String
)

data class MediaLaunchRequest(
    val mediaUrl: String,
    val subtitleUrl: String?,
    val referer: String?
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String,
    isActive: Boolean,
    onUrlChanged: (String) -> Unit,
    onBackToHome: () -> Unit,
    onLaunchPlayer: (MediaLaunchRequest) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var addressInput by remember { mutableStateOf(initialUrl) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var blockedCount by remember { mutableIntStateOf(0) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }
    var customFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var showPicker by remember { mutableStateOf(false) }

    val detectedVideos = remember { mutableStateListOf<DetectedMedia>() }
    var latestSubtitleUrl by remember { mutableStateOf<String?>(null) }

    fun recordMedia(rawUrl: String) {
        val lower = rawUrl.lowercase()
        val isHls = lower.contains(".m3u8")
        val isMp4 = lower.contains(".mp4")
        if (!isHls && !isMp4) return
        if (lower.contains("preview") && lower.contains("thumb")) return
        val normalized = rawUrl.substringBefore("#")
        if (detectedVideos.any { it.url == normalized }) return

        val type = if (isHls) "HLS" else "MP4"
        val parsed = runCatching { Uri.parse(normalized) }.getOrNull()
        val lastSeg = parsed?.lastPathSegment.orEmpty().ifBlank { "فيديو" }
        val host = parsed?.host.orEmpty().removePrefix("www.")
        val label = if (lastSeg.length > 34) lastSeg.take(34) + "…" else "$lastSeg • $host"

        val entry = DetectedMedia(url = normalized, type = type, label = label)
        if (isHls) {
            detectedVideos.add(0, entry) // Prioritize HLS streams
        } else {
            detectedVideos.add(entry)
        }
        if (detectedVideos.size > 15) {
            detectedVideos.removeAt(detectedVideos.lastIndex)
        }
    }

    fun recordSubtitle(rawUrl: String) {
        val lower = rawUrl.lowercase()
        if (lower.contains(".vtt") || lower.contains(".srt") || lower.contains("/api/timedtext")) {
            latestSubtitleUrl = rawUrl
        }
    }

    fun navigateTo(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val target = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.google.com/search?q=${Uri.encode(trimmed)}"
        }
        detectedVideos.clear()
        latestSubtitleUrl = null
        addressInput = target
        webViewRef?.loadUrl(target)
        focusManager.clearFocus()
    }

    // Back button behavior ONLY when BrowserScreen is active (not covered by player)
    BackHandler(enabled = isActive) {
        when {
            customFullscreenView != null -> {
                customFullscreenCallback?.onCustomViewHidden()
                customFullscreenView = null
            }
            webViewRef?.canGoBack() == true -> {
                webViewRef?.goBack()
            }
            else -> onBackToHome()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { webViewRef?.destroy() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Browser Toolbar
            Surface(
                color = CinemaSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        IconButton(onClick = onBackToHome, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Rounded.Home, contentDescription = "الرئيسية", tint = CinemaText, modifier = Modifier.size(20.dp))
                        }

                        // Ad-block shield pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(CinemaEmerald.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 5.dp)
                        ) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = CinemaEmerald, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "$blockedCount",
                                color = CinemaEmerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(Modifier.width(6.dp))

                        // URL Bar
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(CinemaSurfaceHigh)
                                .border(1.dp, CinemaBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp)
                        ) {
                            BasicTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                textStyle = TextStyle(color = CinemaText, fontSize = 13.sp),
                                cursorBrush = SolidColor(CinemaCyan),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Spacer(Modifier.width(4.dp))

                        IconButton(onClick = { webViewRef?.reload() }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = CinemaText, modifier = Modifier.size(20.dp))
                        }
                    }

                    if (pageProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { pageProgress / 100f },
                            color = CinemaCyan,
                            trackColor = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            }

            // WebView (kept alive when CinemaPlayerScreen overlays it)
            Box(modifier = Modifier.weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(android.graphics.Color.parseColor("#050A0E"))
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                setSupportMultipleWindows(false)
                                userAgentString =
                                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                }

                                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                    customFullscreenView = view
                                    customFullscreenCallback = callback
                                }

                                override fun onHideCustomView() {
                                    customFullscreenView = null
                                    customFullscreenCallback = null
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val url = request?.url?.toString().orEmpty()
                                    if (url.isNotEmpty()) {
                                        recordSubtitle(url)
                                        recordMedia(url)
                                        if (AdBlocker.shouldBlock(url)) {
                                            blockedCount++
                                            return AdBlocker.emptyResponse()
                                        }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    if (!url.isNullOrBlank()) {
                                        if (url != currentUrl) {
                                            detectedVideos.clear()
                                            latestSubtitleUrl = null
                                        }
                                        currentUrl = url
                                        addressInput = url
                                        onUrlChanged(url)
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    view?.evaluateJavascript(AdBlocker.INJECT_CLEANUP_JS, null)
                                    if (!url.isNullOrBlank()) {
                                        currentUrl = url
                                        addressInput = url
                                        onUrlChanged(url)
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val u = request?.url?.toString().orEmpty()
                                    if (u.startsWith("http://") || u.startsWith("https://")) {
                                        if (AdBlocker.shouldBlock(u)) {
                                            blockedCount++
                                            return true
                                        }
                                        return false
                                    }
                                    return true
                                }
                            }

                            webViewRef = this
                            loadUrl(initialUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Floating "Open in Cinema Player" button
                AnimatedVisibility(
                    visible = detectedVideos.isNotEmpty() && customFullscreenView == null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, bottom = 18.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CinemaCyan,
                        shadowElevation = 10.dp,
                        modifier = Modifier.clickable {
                            if (detectedVideos.size == 1) {
                                val single = detectedVideos.first()
                                onLaunchPlayer(
                                    MediaLaunchRequest(
                                        mediaUrl = single.url,
                                        subtitleUrl = latestSubtitleUrl,
                                        referer = currentUrl
                                    )
                                )
                            } else {
                                showPicker = true
                            }
                        }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF03131A),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "مشغّل سينما",
                                color = Color(0xFF03131A),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF03131A))
                            ) {
                                Text(
                                    text = "${detectedVideos.size}",
                                    color = CinemaCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (!latestSubtitleUrl.isNullOrBlank()) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Subtitles,
                                    contentDescription = "ترجمة جاهزة",
                                    tint = Color(0xFF03131A),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Fullscreen HTML5 Video container (when using page's own player)
        customFullscreenView?.let { fsView ->
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        (fsView.parent as? ViewGroup)?.removeView(fsView)
                        addView(
                            fsView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Multi-Video Picker Dialog (avoids ads/short clips!)
        if (showPicker) {
            AlertDialog(
                onDismissRequest = { showPicker = false },
                containerColor = CinemaSurface,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = CinemaCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("اختر الفيديو المطلوب", color = CinemaText, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                },
                text = {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(detectedVideos) { idx, item ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CinemaSurfaceHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, CinemaBorder, RoundedCornerShape(12.dp))
                                    .clickable {
                                        showPicker = false
                                        onLaunchPlayer(
                                            MediaLaunchRequest(
                                                mediaUrl = item.url,
                                                subtitleUrl = latestSubtitleUrl,
                                                referer = currentUrl
                                            )
                                        )
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (item.type == "HLS") {
                                            CinemaYellow.copy(alpha = 0.2f)
                                        } else {
                                            CinemaCyan.copy(alpha = 0.2f)
                                        }
                                    ) {
                                        Text(
                                            text = item.type,
                                            color = if (item.type == "HLS") CinemaYellow else CinemaCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = "${idx + 1}. ${item.label}",
                                        color = CinemaText,
                                        fontSize = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showPicker = false }) {
                        Text("إغلاق", color = CinemaMuted)
                    }
                }
            )
        }
    }
}
