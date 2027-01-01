package com.motarjama.cinema.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.motarjama.cinema.browser.ParallelSubtitleEngine
import com.motarjama.cinema.browser.SubtitleParser
import com.motarjama.cinema.player.OutlinedTextView
import com.motarjama.cinema.ui.theme.CinemaBorder
import com.motarjama.cinema.ui.theme.CinemaCyan
import com.motarjama.cinema.ui.theme.CinemaMuted
import com.motarjama.cinema.ui.theme.CinemaRed
import com.motarjama.cinema.ui.theme.CinemaSurface
import com.motarjama.cinema.ui.theme.CinemaText
import com.motarjama.cinema.ui.theme.CinemaYellow
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CinemaPlayerScreen(
    request: MediaLaunchRequest,
    apiKey: String,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    val engine = remember(request.mediaUrl) {
        ParallelSubtitleEngine(cacheDir = context.cacheDir)
    }
    val translationState by engine.state.collectAsState()

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var userStartedEarly by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var isLandscape by remember { mutableStateOf(false) }
    var syncOffsetMs by remember { mutableLongStateOf(0L) }
    var showErrorToast by remember { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var sliderDragFraction by remember { mutableFloatStateOf(0f) }

    // Start parallel whole-video translation immediately
    LaunchedEffect(request.mediaUrl, request.subtitleUrl, apiKey) {
        engine.start(
            scope = scope,
            apiKey = apiKey,
            mediaUrl = request.mediaUrl,
            subtitleUrl = request.subtitleUrl,
            referer = request.referer
        )
    }

    // Also kick off playback automatically once the first batch arrives OR user taps "Play Now"
    val waitingForFirstBatch = !userStartedEarly && translationState.readyChunks == 0 && translationState.isTranslating
    LaunchedEffect(isPrepared, waitingForFirstBatch) {
        if (isPrepared && !waitingForFirstBatch && !isPlaying) {
            videoViewRef?.start()
            isPlaying = true
        }
    }

    // Poll playback position smoothly
    LaunchedEffect(videoViewRef, isPrepared) {
        while (true) {
            val vv = videoViewRef
            if (vv != null && isPrepared) {
                runCatching {
                    positionMs = vv.currentPosition.toLong().coerceAtLeast(0L)
                    val d = vv.duration.toLong()
                    if (d > 0L) durationMs = d
                    isPlaying = vv.isPlaying
                }
            }
            delay(200L)
        }
    }

    // Auto-hide controls while playing
    LaunchedEffect(controlsVisible, isPlaying, isDraggingSlider) {
        if (controlsVisible && isPlaying && !isDraggingSlider) {
            delay(3500L)
            controlsVisible = false
        }
    }

    // Restore portrait on exit & stop engine cleanly
    DisposableEffect(Unit) {
        onDispose {
            engine.stop()
            runCatching { videoViewRef?.stopPlayback() }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    BackHandler {
        onClose()
    }

    fun togglePlayPause() {
        val vv = videoViewRef ?: return
        if (!isPrepared) return
        if (vv.isPlaying) {
            vv.pause()
            isPlaying = false
        } else {
            userStartedEarly = true
            vv.start()
            isPlaying = true
        }
        controlsVisible = true
    }

    fun seekBy(deltaMs: Long) {
        val vv = videoViewRef ?: return
        if (!isPrepared) return
        val target = (vv.currentPosition.toLong() + deltaMs)
            .coerceIn(0L, durationMs.coerceAtLeast(0L))
        vv.seekTo(target.toInt())
        positionMs = target
        controlsVisible = true
    }

    fun toggleRotate() {
        isLandscape = !isLandscape
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    val activeSubtitle = translationState.findCueAt(positionMs, syncOffsetMs)
    val translatedFraction = if (durationMs > 0L) {
        (translationState.translatedUpToMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val playbackFraction = if (isDraggingSlider) {
        sliderDragFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // VideoView Surface
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    val headers = mutableMapOf<String, String>()
                    if (!request.referer.isNullOrBlank()) {
                        headers["Referer"] = request.referer
                    }
                    setVideoURI(Uri.parse(request.mediaUrl), headers)
                    setOnPreparedListener { mp: MediaPlayer ->
                        isPrepared = true
                        durationMs = mp.duration.toLong().coerceAtLeast(0L)
                        if (!waitingForFirstBatch) {
                            start()
                            isPlaying = true
                        }
                    }
                    setOnCompletionListener {
                        isPlaying = false
                        controlsVisible = true
                    }
                    setOnErrorListener { _, _, _ ->
                        controlsVisible = true
                        true
                    }
                    videoViewRef = this
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.Center)
        )

        // Gesture Layer: Single tap toggles controls, Double tap left/right skips ±10s
        Row(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { seekBy(10_000L) } // RTL right side = +10s
                        )
                    }
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { seekBy(-10_000L) } // RTL left side = -10s
                        )
                    }
            )
        }

        // Pure Crisp Arabic Subtitle Overlay (0% background, black stroke)
        if (activeSubtitle.isNotBlank()) {
            AndroidView(
                factory = { ctx -> OutlinedTextView(ctx) },
                update = { tv -> tv.text = activeSubtitle },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        start = 24.dp,
                        end = 24.dp,
                        bottom = if (controlsVisible) 136.dp else 32.dp
                    )
                    .fillMaxWidth()
            )
        }

        // Netflix-Style Auto-Hiding Controls Overlay
        AnimatedVisibility(
            visible = controlsVisible || waitingForFirstBatch,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.70f),
                                Color.Transparent,
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.82f)
                            )
                        )
                    )
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Top Bar: Back + Tiny Numeric Translation Badge + Rotate
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .align(Alignment.TopCenter)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color.White
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    // Compact numeric translation badge (0 -> 1 -> 2 ...)
                    val badgeColor = when {
                        translationState.errorText != null -> CinemaRed
                        translationState.readyChunks > 0 -> CinemaYellow
                        else -> CinemaCyan
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.60f),
                        modifier = Modifier
                            .border(1.dp, badgeColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .clickable {
                                if (translationState.errorText != null) showErrorToast = !showErrorToast
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            if (translationState.isTranslating) {
                                CircularProgressIndicator(
                                    color = badgeColor,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(12.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Subtitles,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            val countText = if (translationState.totalChunks > 0) {
                                "${translationState.readyChunks}/${translationState.totalChunks}"
                            } else {
                                "${translationState.readyChunks}"
                            }
                            Text(
                                text = countText,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    // Rotate Button (doesn't destroy Activity thanks to configChanges)
                    IconButton(onClick = { toggleRotate() }) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = "تدوير الشاشة",
                            tint = Color.White
                        )
                    }
                }

                // Optional brief error banner when tapped
                if (showErrorToast && translationState.errorText != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CinemaSurface.copy(alpha = 0.95f),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 60.dp, start = 20.dp, end = 20.dp)
                            .border(1.dp, CinemaRed.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    ) {
                        Text(
                            text = translationState.errorText.orEmpty(),
                            color = CinemaRed,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Center Play/Pause + ±10s OR Initial Wait with "تشغيل الآن"
                if (waitingForFirstBatch) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        CircularProgressIndicator(
                            color = CinemaYellow,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "جارٍ تجهيز أول دفعة ترجمة…",
                            color = CinemaText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                userStartedEarly = true
                                if (isPrepared) {
                                    videoViewRef?.start()
                                    isPlaying = true
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CinemaCyan,
                                contentColor = Color(0xFF03131A)
                            )
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("تشغيل الآن", fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        IconButton(
                            onClick = { seekBy(10_000L) },
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "+10", tint = Color.White, modifier = Modifier.size(30.dp))
                        }

                        IconButton(
                            onClick = { togglePlayPause() },
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(CinemaCyan.copy(alpha = 0.90f))
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "إيقاف" else "تشغيل",
                                tint = Color(0xFF03131A),
                                modifier = Modifier.size(40.dp)
                            )
                        }

                        IconButton(
                            onClick = { seekBy(-10_000L) },
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "-10", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                    }
                }

                // Bottom Bar: Time + SeekBar with YELLOW Translated Layer + ±0.5s Sync Nudge
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    // Seek Bar with built-in YELLOW translated-progress track
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                    ) {
                        // Base track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White.copy(alpha = 0.25f))
                        )
                        // Yellow translated-progress layer
                        if (translatedFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(translatedFraction)
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(CinemaYellow)
                            )
                        }
                        // Interactive slider on top (cyan playback position)
                        Slider(
                            value = playbackFraction,
                            onValueChange = { f ->
                                isDraggingSlider = true
                                sliderDragFraction = f
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0L) {
                                    val target = (sliderDragFraction * durationMs).toLong()
                                    videoViewRef?.seekTo(target.toInt())
                                    positionMs = target
                                }
                                isDraggingSlider = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = CinemaCyan,
                                activeTrackColor = CinemaCyan,
                                inactiveTrackColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${SubtitleParser.formatTimeMs(positionMs)} / ${SubtitleParser.formatTimeMs(durationMs)}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(Modifier.weight(1f))

                        // Subtle Sync Offset Nudge (-0.5s / +0.5s)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Black.copy(alpha = 0.50f),
                            modifier = Modifier.border(1.dp, CinemaBorder, RoundedCornerShape(10.dp))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "-0.5",
                                    color = CinemaMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clickable { syncOffsetMs -= 500L }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                                Text(
                                    text = String.format(Locale.US, "%+.1fs", syncOffsetMs / 1000.0),
                                    color = if (syncOffsetMs == 0L) Color.White else CinemaYellow,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable { syncOffsetMs = 0L }
                                        .padding(horizontal = 4.dp)
                                )
                                Text(
                                    text = "+0.5",
                                    color = CinemaMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clickable { syncOffsetMs += 500L }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
