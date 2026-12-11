package com.cubaselive.mini.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import kotlin.math.log10
import kotlin.math.max

private const val FLOOR_DB = 60f

/** Maps a linear peak (0..1+) to 0..1 on a -60..0 dB scale. */
fun levelToFraction(linear: Float): Float {
    if (linear <= 0.000_001f) return 0f
    return ((20f * log10(linear) + FLOOR_DB) / FLOOR_DB).coerceIn(0f, 1f)
}

private fun zoneColor(position: Float): Color = when {
    position > 0.92f -> Studio.MeterRed
    position > 0.75f -> Studio.MeterYellow
    else -> Studio.MeterGreen
}

/**
 * Horizontal LED-style peak meter with peak hold. In Low-End Mode it is a flat bar fed
 * straight from the engine (no per-frame animation loop).
 */
@Composable
fun LevelMeter(
    level: Float,
    label: String,
    modifier: Modifier = Modifier,
    segments: Int = 32,
) {
    val lowEnd = LocalLowEnd.current
    val target by rememberUpdatedState(levelToFraction(level))
    var shown by remember { mutableFloatStateOf(0f) }
    var hold by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lowEnd) {
        if (lowEnd) {
            shown = 0f
            hold = 0f
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        var holdTime = 0f
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
            last = now
            val t = target
            shown = if (t >= shown) t else max(t, shown - dt * 1.6f)
            if (shown >= hold) {
                hold = shown
                holdTime = 0f
            } else {
                holdTime += dt
                if (holdTime > 0.8f) hold = max(shown, hold - dt * 0.9f)
            }
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 22.dp)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Studio.Label, modifier = Modifier.widthIn(min = 44.dp))
        Spacer(Modifier.width(8.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(14.dp),
        ) {
            val level01 = if (lowEnd) target else shown
            if (lowEnd) {
                drawRoundRect(Studio.Outline, size = this.size, cornerRadius = CornerRadius(3.dp.toPx()))
                if (level01 > 0f) {
                    drawRoundRect(
                        color = zoneColor(level01),
                        size = Size(this.size.width * level01, this.size.height),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            } else {
                val gap = 2.dp.toPx()
                val segW = (this.size.width - gap * (segments - 1)) / segments
                val corner = CornerRadius(2.dp.toPx())
                val litCount = level01 * segments
                for (i in 0 until segments) {
                    val color = zoneColor((i + 1f) / segments)
                    val on = i + 0.5f < litCount
                    drawRoundRect(
                        color = if (on) color else color.copy(alpha = 0.12f),
                        topLeft = Offset(i * (segW + gap), 0f),
                        size = Size(segW, this.size.height),
                        cornerRadius = corner,
                    )
                }
                if (hold > 0.02f) {
                    val index = (hold * segments).toInt().coerceIn(0, segments - 1)
                    drawRoundRect(
                        color = zoneColor((index + 1f) / segments),
                        topLeft = Offset(index * (segW + gap), 0f),
                        size = Size(segW, this.size.height),
                        cornerRadius = corner,
                    )
                }
            }
        }
    }
}

/** Gain-reduction bar: fills from the right as the compressor / gate pulls the level down. */
@Composable
fun ReductionMeter(
    reductionDb: Float,
    label: String,
    modifier: Modifier = Modifier,
    maxDb: Float = 24f,
) {
    val fraction = (reductionDb / maxDb).coerceIn(0f, 1f)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 22.dp)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Studio.Label, modifier = Modifier.widthIn(min = 44.dp))
        Spacer(Modifier.width(8.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(8.dp),
        ) {
            val corner = CornerRadius(4.dp.toPx())
            drawRoundRect(Studio.Outline, size = this.size, cornerRadius = corner)
            if (fraction > 0f) {
                val w = this.size.width * fraction
                drawRoundRect(
                    color = Studio.Violet,
                    topLeft = Offset(this.size.width - w, 0f),
                    size = Size(w, this.size.height),
                    cornerRadius = corner,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = UiText.db1(-reductionDb),
            style = Studio.Value,
            modifier = Modifier.widthIn(min = 56.dp),
        )
    }
}
