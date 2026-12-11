package com.cubaselive.mini.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cubaselive.mini.ui.theme.Studio

enum class Glyph { Mic, MicOff, Lock, Warning }

/** Small vector illustration for empty / error / permission screens. Pure Canvas, no assets. */
@Composable
fun Illustration(
    glyph: Glyph,
    modifier: Modifier = Modifier,
    tint: Color = Studio.Accent,
    illustrationSize: Dp = 128.dp,
) {
    Canvas(modifier.size(illustrationSize)) {
        val w = this.size.width
        val center = Offset(w / 2f, this.size.height / 2f)
        drawCircle(color = tint.copy(alpha = 0.07f), radius = w * 0.5f, center = center)
        drawCircle(color = tint.copy(alpha = 0.12f), radius = w * 0.38f, center = center)
        drawCircle(
            color = tint.copy(alpha = 0.35f),
            radius = w * 0.38f,
            center = center,
            style = Stroke(width = w * 0.012f),
        )
        val sw = w * 0.045f
        when (glyph) {
            Glyph.Mic -> drawMic(tint, sw)
            Glyph.MicOff -> {
                drawMic(tint, sw)
                drawLine(
                    color = Studio.Danger,
                    start = Offset(w * 0.30f, this.size.height * 0.26f),
                    end = Offset(w * 0.70f, this.size.height * 0.76f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }
            Glyph.Lock -> drawLock(tint, sw)
            Glyph.Warning -> drawWarning(tint, sw)
        }
    }
}

private fun DrawScope.drawMic(color: Color, sw: Float) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val capW = w * 0.2f
    val capH = h * 0.3f
    val top = h * 0.24f
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - capW / 2f, top),
        size = Size(capW, capH),
        cornerRadius = CornerRadius(capW / 2f),
        style = Stroke(width = sw),
    )
    val arcW = w * 0.34f
    val arcTop = top + capH * 0.45f
    drawArc(
        color = color,
        startAngle = 0f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(cx - arcW / 2f, arcTop),
        size = Size(arcW, arcW),
        style = Stroke(width = sw, cap = StrokeCap.Round),
    )
    val stemTop = arcTop + arcW
    val stemBottom = stemTop + h * 0.07f
    drawLine(color, Offset(cx, stemTop), Offset(cx, stemBottom), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(cx - w * 0.09f, stemBottom), Offset(cx + w * 0.09f, stemBottom), strokeWidth = sw, cap = StrokeCap.Round)
}

private fun DrawScope.drawLock(color: Color, sw: Float) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val bodyW = w * 0.34f
    val bodyH = h * 0.24f
    val bodyTop = h * 0.46f
    val shackleW = bodyW * 0.62f
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(cx - shackleW / 2f, bodyTop - shackleW * 0.8f),
        size = Size(shackleW, shackleW),
        style = Stroke(width = sw, cap = StrokeCap.Round),
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - bodyW / 2f, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(w * 0.04f),
    )
    drawCircle(color = Studio.Bg, radius = w * 0.025f, center = Offset(cx, bodyTop + bodyH * 0.45f))
    drawLine(Studio.Bg, Offset(cx, bodyTop + bodyH * 0.45f), Offset(cx, bodyTop + bodyH * 0.75f), strokeWidth = sw * 0.6f, cap = StrokeCap.Round)
}

private fun DrawScope.drawWarning(color: Color, sw: Float) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val top = h * 0.26f
    val bottom = h * 0.72f
    val half = w * 0.22f
    val path = Path().apply {
        moveTo(cx, top)
        lineTo(cx + half, bottom)
        lineTo(cx - half, bottom)
        close()
    }
    drawPath(path, color = color, style = Stroke(width = sw, join = StrokeJoin.Round, cap = StrokeCap.Round))
    drawLine(color, Offset(cx, h * 0.40f), Offset(cx, h * 0.55f), strokeWidth = sw, cap = StrokeCap.Round)
    drawCircle(color = color, radius = sw * 0.6f, center = Offset(cx, h * 0.63f))
}
