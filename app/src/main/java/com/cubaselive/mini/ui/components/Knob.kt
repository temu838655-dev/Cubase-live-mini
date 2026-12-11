package com.cubaselive.mini.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SWEEP_START = 135f
private const val SWEEP_TOTAL = 270f

/**
 * Rotary control. Drag up/down to change the value, double-tap to reset to [defaultValue].
 * Exposes slider semantics so TalkBack can adjust it.
 */
@Composable
fun Knob(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    defaultValue: Float = valueRange.start,
    accent: Color = Studio.Accent,
    knobSize: Dp = 60.dp,
) {
    val lowEnd = LocalLowEnd.current
    val haptics = LocalHapticFeedback.current
    val latestValue by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onValueChange)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(value) }

    val shown = if (dragging) dragValue else value
    val rangeStart = valueRange.start
    val rangeEnd = valueRange.endInclusive
    val span = rangeEnd - rangeStart
    val fraction = if (span > 0f) ((shown - rangeStart) / span).coerceIn(0f, 1f) else 0f

    Column(
        modifier
            .widthIn(min = 64.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(shown, valueRange)
                setProgress { target ->
                    latestOnChange(target.coerceIn(rangeStart, rangeEnd))
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            Modifier
                .size(knobSize)
                .pointerInput(rangeStart, rangeEnd) {
                    val travelPx = 220.dp.toPx()
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragValue = latestValue
                            dragging = true
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, dragAmount ->
                        change.consume()
                        val range = rangeEnd - rangeStart
                        dragValue = (dragValue - dragAmount / travelPx * range).coerceIn(rangeStart, rangeEnd)
                        latestOnChange(dragValue)
                    }
                }
                .pointerInput(defaultValue) {
                    detectTapGestures(
                        onDoubleTap = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnChange(defaultValue)
                        },
                    )
                },
        ) {
            val dim = this.size.minDimension
            val strokeW = dim * 0.10f
            val inset = strokeW / 2f + 1f
            val arcTopLeft = Offset(inset, inset)
            val arcSize = Size(this.size.width - inset * 2f, this.size.height - inset * 2f)
            val sweep = SWEEP_TOTAL * fraction

            drawArc(
                color = Studio.Outline,
                startAngle = SWEEP_START,
                sweepAngle = SWEEP_TOTAL,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            if (sweep > 0.5f) {
                if (!lowEnd) {
                    drawArc(
                        color = accent.copy(alpha = 0.22f),
                        startAngle = SWEEP_START,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokeW * 2f, cap = StrokeCap.Round),
                    )
                }
                drawArc(
                    color = accent,
                    startAngle = SWEEP_START,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }

            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val bodyRadius = dim / 2f - strokeW * 1.5f
            if (lowEnd) {
                drawCircle(color = Studio.SurfaceTop, radius = bodyRadius, center = center)
            } else {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Studio.SurfaceTop, Studio.Surface),
                        center = center,
                        radius = bodyRadius,
                    ),
                    radius = bodyRadius,
                    center = center,
                )
            }
            drawCircle(
                color = Studio.OutlineStrong,
                radius = bodyRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            val angle = (SWEEP_START + sweep) * (PI.toFloat() / 180f)
            val dirX = cos(angle)
            val dirY = sin(angle)
            drawLine(
                color = if (sweep > 0.5f) accent else Studio.TextSecondary,
                start = Offset(center.x + dirX * bodyRadius * 0.35f, center.y + dirY * bodyRadius * 0.35f),
                end = Offset(center.x + dirX * bodyRadius * 0.88f, center.y + dirY * bodyRadius * 0.88f),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(valueText, style = Studio.Value, textAlign = TextAlign.Center, maxLines = 1)
        Text(label, style = Studio.Label, textAlign = TextAlign.Center, maxLines = 1)
    }
}
