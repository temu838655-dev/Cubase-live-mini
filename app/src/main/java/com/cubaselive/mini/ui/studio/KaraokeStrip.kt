package com.cubaselive.mini.ui.studio

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.Meters
import com.cubaselive.mini.audio.MicHealth
import com.cubaselive.mini.audio.NoteNames
import com.cubaselive.mini.audio.ScaleKind
import com.cubaselive.mini.audio.TunerParams
import com.cubaselive.mini.ui.components.FeatureGlyph
import com.cubaselive.mini.ui.components.FeatureIcon
import com.cubaselive.mini.ui.components.IconKnob
import com.cubaselive.mini.ui.components.LevelMeter
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs

private val OffGrey = Color(0xFF7B8497)

/**
 * The always-visible controls of a live singer: power button, mic level, key and pitch needle.
 * Everything else lives behind the icon grid.
 */
@Composable
fun KaraokeStrip(
    status: EngineStatus,
    busy: Boolean,
    tuner: TunerParams,
    followKey: Boolean,
    keyShift: Int,
    meters: StateFlow<Meters>,
    micHealth: StateFlow<MicHealth>,
    onTogglePower: () -> Unit,
    onTranspose: (Int) -> Unit,
    onOpenAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lowEnd = LocalLowEnd.current
    val shape = RoundedCornerShape(22.dp)
    val surface = if (lowEnd) {
        Modifier
            .background(Studio.Surface, shape)
            .border(1.dp, Studio.Outline, shape)
    } else {
        Modifier
            .background(Brush.verticalGradient(listOf(Color(0xFF1E222C), Color(0xFF12141A))), shape)
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x0FFFFFFF))), shape)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PowerButton(status = status, busy = busy, onClick = onTogglePower)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MicMeter(meters)
                MicHint(status = status, micHealth = micHealth)
            }
            AutoPill(onClick = onOpenAuto)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KeyStepper(tuner = tuner, followKey = followKey, keyShift = keyShift, onTranspose = onTranspose)
            MiniPitch(meters, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PowerButton(status: EngineStatus, busy: Boolean, onClick: () -> Unit, size: Dp = 64.dp) {
    val lowEnd = LocalLowEnd.current
    val running = status == EngineStatus.Running
    val accent = when (status) {
        EngineStatus.Running -> Studio.Accent
        EngineStatus.Starting, EngineStatus.Restarting -> Studio.Warning
        EngineStatus.Error -> Studio.Danger
        EngineStatus.Stopped -> OffGrey
    }
    val label = if (running) UiText.STRIP_POWER_ON else UiText.STRIP_POWER_OFF
    Box(
        Modifier
            .size(size)
            .semantics { contentDescription = label }
            .clip(CircleShape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (running && !lowEnd) PulseRing(accent, size)
        IconKnob(icon = FeatureIcon.Power, accent = accent, knobSize = size - 8.dp)
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(size - 4.dp),
                color = Studio.Bg,
                strokeWidth = 3.dp,
            )
        }
    }
}

@Composable
private fun PulseRing(color: Color, size: Dp) {
    val transition = rememberInfiniteTransition(label = "power-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pulse-alpha",
    )
    Box(
        Modifier
            .size(size)
            .border(2.dp, color.copy(alpha = alpha), CircleShape),
    )
}

@Composable
private fun MicMeter(meters: StateFlow<Meters>) {
    val flow = remember(meters) { meters.map { it.inPeak }.distinctUntilChanged() }
    val level by flow.collectAsStateWithLifecycle(initialValue = 0f)
    LevelMeter(level = level, label = UiText.STRIP_MIC, segments = 24)
}

@Composable
private fun MicHint(status: EngineStatus, micHealth: StateFlow<MicHealth>) {
    val health by micHealth.collectAsStateWithLifecycle()
    val (text, color) = when {
        status == EngineStatus.Stopped -> UiText.STRIP_HINT_OFF to Studio.TextSecondary
        health == MicHealth.NoSignal -> UiText.MIC_NO_SIGNAL to Studio.Danger
        health == MicHealth.Retrying -> UiText.MIC_RETRYING to Studio.Warning
        else -> "" to Studio.TextSecondary
    }
    if (text.isNotEmpty()) {
        Text(text, style = Studio.BodyDim.copy(color = color, fontSize = 12.sp, lineHeight = 15.sp))
    }
}

@Composable
private fun AutoPill(onClick: () -> Unit) {
    val lowEnd = LocalLowEnd.current
    val shape = RoundedCornerShape(50)
    val fill = if (lowEnd) {
        Brush.horizontalGradient(listOf(Studio.Accent, Studio.Accent))
    } else {
        Brush.horizontalGradient(listOf(Studio.Accent, Color(0xFF6FA8FF)))
    }
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp)
            .semantics { contentDescription = UiText.FEATURE_AUTO },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeatureGlyph(FeatureIcon.Auto, tint = Studio.Bg, glyphSize = 20.dp)
        Spacer(Modifier.width(6.dp))
        Text(UiText.STRIP_AUTO, style = Studio.Button.copy(color = Studio.Bg, fontSize = 14.sp))
    }
}

@Composable
private fun KeyStepper(tuner: TunerParams, followKey: Boolean, keyShift: Int, onTranspose: (Int) -> Unit) {
    val keyText = if (tuner.scale == ScaleKind.Chromatic) {
        UiText.STRIP_KEY_ANY
    } else {
        NoteNames.key(tuner.keyRoot, tuner.scale == ScaleKind.Minor)
    }
    val sub = buildString {
        append(UiText.STRIP_KEY)
        if (followKey) append(" · ").append(UiText.STRIP_KEY_FOLLOW)
        if (keyShift != 0) append(" ").append(UiText.keyShift(keyShift))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StepCircle(FeatureIcon.Minus, UiText.KEY_DOWN_DESC) { onTranspose(-1) }
        Column(Modifier.widthIn(min = 76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(keyText, style = Studio.BigValue.copy(fontSize = 20.sp), maxLines = 1)
            Text(sub, style = Studio.Label.copy(fontSize = 10.sp), maxLines = 1)
        }
        StepCircle(FeatureIcon.Plus, UiText.KEY_UP_DESC) { onTranspose(1) }
    }
}

@Composable
private fun StepCircle(icon: FeatureIcon, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Studio.SurfaceTop)
            .border(1.dp, Studio.OutlineStrong, CircleShape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FeatureGlyph(icon, tint = Studio.TextPrimary, glyphSize = 20.dp)
    }
}

/** Sung note and a needle showing how far from the note the voice is. */
@Composable
fun MiniPitch(meters: StateFlow<Meters>, modifier: Modifier = Modifier) {
    val flow = remember(meters) { meters.map { toPitchUi(it) }.distinctUntilChanged() }
    val pitch by flow.collectAsStateWithLifecycle(initialValue = PitchUi(null, 0, null))
    val needle = when {
        pitch.note == null -> Studio.TextDisabled
        abs(pitch.cents) <= 10 -> Studio.MeterGreen
        abs(pitch.cents) <= 25 -> Studio.MeterYellow
        else -> Studio.MeterRed
    }
    val description = pitch.note?.let { "$it, ${UiText.cents(pitch.cents)}" } ?: UiText.AT_NO_PITCH
    Row(
        modifier
            .heightIn(min = 44.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pitch.note ?: UiText.AT_NO_PITCH,
            style = Studio.BigValue.copy(fontSize = 20.sp, color = needle),
            maxLines = 1,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        Spacer(Modifier.width(6.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(30.dp),
        ) {
            val w = size.width
            val h = size.height
            val mid = w / 2f
            val y = h / 2f
            drawLine(Studio.Outline, Offset(0f, y), Offset(w, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Studio.Accent.copy(alpha = 0.8f), Offset(mid, y - h * 0.38f), Offset(mid, y + h * 0.38f), strokeWidth = 2.dp.toPx())
            if (pitch.note != null) {
                val x = mid + (pitch.cents / 50f) * (w / 2f - 7.dp.toPx())
                drawCircle(needle.copy(alpha = 0.25f), radius = 10.dp.toPx(), center = Offset(x, y))
                drawCircle(needle, radius = 6.dp.toPx(), center = Offset(x, y))
            }
        }
    }
}

/** Slim control bar drawn over the full-screen video: exit, mic power, key and pitch needle. */
@Composable
fun FullscreenBar(
    status: EngineStatus,
    busy: Boolean,
    tuner: TunerParams,
    followKey: Boolean,
    keyShift: Int,
    meters: StateFlow<Meters>,
    onTogglePower: () -> Unit,
    onTranspose: (Int) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(32.dp)
    Row(
        modifier
            .background(Color(0xCC0D0E12), shape)
            .border(1.dp, Color(0x33FFFFFF), shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StepCircle(FeatureIcon.Close, UiText.YT_EXIT_FULLSCREEN, onExit)
        PowerButton(status = status, busy = busy, onClick = onTogglePower, size = 52.dp)
        KeyStepper(tuner = tuner, followKey = followKey, keyShift = keyShift, onTranspose = onTranspose)
        MiniPitch(meters, Modifier.width(150.dp))
    }
}
