package com.cubaselive.mini.ui.youtube

import android.content.ClipboardManager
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
    playerHeight: Dp,
    onToggleMini: () -> Unit,
    onPip: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val ui by session.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pasteFailed by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val shape = RoundedCornerShape(18.dp)
        if (mini) {
            Row(
                Modifier
                    .fillMaxWidth()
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
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(playerHeight)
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
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
            )
        }
    }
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
