package com.cubaselive.mini.ui.youtube

import android.content.ClipboardManager
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cubaselive.mini.ui.theme.LocalLowEnd
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.CapturePhase
import com.cubaselive.mini.audio.CaptureState
import com.cubaselive.mini.ui.components.GhostButton
import com.cubaselive.mini.ui.components.InlineMessage
import com.cubaselive.mini.ui.components.LevelMeter
import com.cubaselive.mini.ui.components.PrimaryButton
import com.cubaselive.mini.ui.components.ShimmerBox
import com.cubaselive.mini.ui.components.StudioChip
import com.cubaselive.mini.ui.components.StudioPanel
import com.cubaselive.mini.ui.components.StudioSlider
import com.cubaselive.mini.ui.components.SwitchRow
import com.cubaselive.mini.ui.components.Tone
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import com.cubaselive.mini.youtube.YoutubeSession
import kotlinx.coroutines.flow.StateFlow

private val MINI_WIDTH = 128.dp
private val MINI_HEIGHT = 72.dp
private const val MINI_SCALE = 1f / 3f

/** Attaches the process-wide YouTube WebView to the composition. */
@Composable
fun YoutubeWebView(session: YoutubeSession, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AndroidView(
        factory = { session.attach(context) },
        modifier = modifier,
        onRelease = { session.detach() },
    )
}

/** The player shown alone while the app is in picture-in-picture. */
@Composable
fun YoutubePipPlayer(session: YoutubeSession, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black)) {
        YoutubeWebView(session, Modifier.fillMaxSize())
    }
}

@Composable
fun YoutubePlayerSection(
    session: YoutubeSession,
    mini: Boolean,
    browseHeight: Dp,
    watchHeight: Dp,
    fill: Boolean,
    onToggleMini: () -> Unit,
    onPip: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val ui by session.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lowEnd = LocalLowEnd.current
    var pasteFailed by remember { mutableStateOf(false) }
    var fullscreenFailed by remember { mutableStateOf(false) }

    val targetHeight = if (ui.watching) watchHeight else browseHeight
    val animatedHeight by animateDpAsState(
        targetValue = targetHeight,
        animationSpec = if (lowEnd) snap() else tween(280),
        label = "player-height",
    )

    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)
        if (mini) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(MINI_HEIGHT),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(MINI_WIDTH)
                        .height(MINI_HEIGHT)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.TopStart,
                ) {
                    YoutubeWebView(
                        session,
                        Modifier
                            .requiredSize(MINI_WIDTH / MINI_SCALE, MINI_HEIGHT / MINI_SCALE)
                            .graphicsLayer {
                                scaleX = MINI_SCALE
                                scaleY = MINI_SCALE
                            },
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .semantics { contentDescription = UiText.YT_EXPAND }
                            .clickable(onClick = onToggleMini),
                    )
                }
                Text(UiText.YT_MINI_HINT, style = Studio.BodyDim, modifier = Modifier.weight(1f))
            }
        } else {
            val size = if (fill) Modifier.weight(1f) else Modifier.height(animatedHeight)
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(size)
                    .clip(shape)
                    .background(Color.Black)
                    .border(1.dp, Studio.Outline, shape),
            ) {
                YoutubeWebView(session, Modifier.fillMaxSize())
                if (!ui.ready && ui.error == null) {
                    ShimmerBox(Modifier.fillMaxSize(), shape = shape)
                }
                if (ui.loading && ui.error == null) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(2.dp),
                        color = Studio.Accent,
                        trackColor = Color.Transparent,
                    )
                }
                val error = ui.error
                if (error != null) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Studio.Bg)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(UiText.YT_ERROR_TITLE, style = Studio.Title.copy(fontSize = 16.sp), textAlign = TextAlign.Center)
                        Text(error, style = Studio.BodyDim, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp))
                        GhostButton(text = UiText.RETRY, onClick = { session.reload() })
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!mini) {
                StudioChip(
                    UiText.YT_FULLSCREEN,
                    selected = false,
                    onClick = {
                        fullscreenFailed = false
                        session.enterFullscreen { fullscreenFailed = true }
                    },
                )
            }
            StudioChip(if (mini) UiText.YT_EXPAND else UiText.YT_MINI, selected = mini, onClick = onToggleMini)
            if (onPip != null) StudioChip(UiText.YT_PIP, selected = false, onClick = onPip)
            StudioChip(UiText.YT_BACK, selected = false, onClick = { session.goBack() }, enabled = ui.canGoBack)
            StudioChip(UiText.YT_HOME, selected = false, onClick = { session.home() })
            StudioChip(UiText.YT_RELOAD, selected = false, onClick = { session.reload() })
            StudioChip(
                UiText.YT_PASTE,
                selected = false,
                onClick = { pasteFailed = !session.openPasted(readClipboard(context)) },
            )
        }

        if (pasteFailed) {
            InlineMessage(
                text = UiText.YT_PASTE_INVALID,
                tone = Tone.Warning,
                actionLabel = UiText.DISMISS,
                onAction = { pasteFailed = false },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (fullscreenFailed) {
            InlineMessage(
                text = UiText.YT_FULLSCREEN_FAILED,
                tone = Tone.Info,
                actionLabel = UiText.DISMISS,
                onAction = { fullscreenFailed = false },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * The page's own full-screen video surface, forced to landscape with the system bars hidden.
 * [overlay] draws the singer's controls on top; Back leaves full screen.
 */
@Composable
fun YoutubeFullscreen(
    session: YoutubeSession,
    video: View,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val activity = context.findActivity()
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previous = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = previous
        }
    }
    BackHandler { session.exitFullscreen() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        key(video) {
            AndroidView(
                factory = {
                    (video.parent as? ViewGroup)?.removeView(video)
                    video
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        overlay()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun readClipboard(context: Context): String {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return ""
    val clip = manager.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
}

@Composable
fun BackingPanel(
    captureState: CaptureState,
    captureSupported: Boolean,
    level: StateFlow<Float>,
    recordOffset: StateFlow<Float>,
    engineRunning: Boolean,
    recordBacking: Boolean,
    autoPip: Boolean,
    pipAvailable: Boolean,
    onToggleCapture: () -> Unit,
    onRecordBacking: (Boolean) -> Unit,
    onAutoPip: (Boolean) -> Unit,
    onOffset: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = when (captureState.phase) {
        CapturePhase.Active -> Studio.Accent
        CapturePhase.Failed -> Studio.Danger
        else -> Studio.Violet
    }
    StudioPanel(UiText.PANEL_BACKING, modifier, accent = accent) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!captureSupported) {
                InlineMessage(text = UiText.CAP_NEEDS_Q, tone = Tone.Info)
            } else {
                val statusText = when (captureState.phase) {
                    CapturePhase.Idle -> UiText.CAP_IDLE
                    CapturePhase.Starting -> UiText.CAP_STARTING
                    CapturePhase.Active -> UiText.CAP_ACTIVE
                    CapturePhase.Failed -> UiText.CAP_FAILED_TITLE
                }
                Text(statusText, style = Studio.Body)
                PrimaryButton(
                    text = if (captureState.isOn) UiText.CAP_STOP else UiText.CAP_START,
                    onClick = onToggleCapture,
                    modifier = Modifier.fillMaxWidth(),
                    loading = captureState.phase == CapturePhase.Starting,
                    container = if (captureState.isOn) Studio.Danger else Studio.Accent,
                )
                if (captureState.phase == CapturePhase.Failed && captureState.message != null) {
                    InlineMessage(
                        text = captureState.message,
                        tone = Tone.Danger,
                        title = UiText.CAP_FAILED_TITLE,
                        actionLabel = UiText.RETRY,
                        onAction = onToggleCapture,
                    )
                }
                if (captureState.isOn && !engineRunning) {
                    InlineMessage(text = UiText.CAP_NEEDS_ENGINE, tone = Tone.Warning)
                }
                CaptureLevel(level)
                OffsetSlider(recordOffset, onOffset)
                SwitchRow(
                    title = UiText.CAP_REC_TITLE,
                    subtitle = UiText.CAP_REC_SUB,
                    checked = recordBacking,
                    onCheckedChange = onRecordBacking,
                )
            }
            if (pipAvailable) {
                SwitchRow(
                    title = UiText.CAP_PIP_TITLE,
                    subtitle = UiText.CAP_PIP_SUB,
                    checked = autoPip,
                    onCheckedChange = onAutoPip,
                )
            }
            Text(UiText.CAP_HINT, style = Studio.BodyDim)
        }
    }
}

@Composable
private fun CaptureLevel(level: StateFlow<Float>) {
    val value by level.collectAsStateWithLifecycle()
    LevelMeter(level = value, label = UiText.CAP_LEVEL)
}

@Composable
private fun OffsetSlider(recordOffset: StateFlow<Float>, onOffset: (Float) -> Unit) {
    val offset by recordOffset.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StudioSlider(
            label = UiText.CAP_OFFSET,
            valueText = UiText.ms(offset),
            value = offset.coerceIn(0f, MAX_OFFSET_MS),
            onValueChange = onOffset,
            range = 0f..MAX_OFFSET_MS,
        )
        Text(UiText.CAP_OFFSET_HINT, style = Studio.BodyDim)
    }
}

private const val MAX_OFFSET_MS = 500f
