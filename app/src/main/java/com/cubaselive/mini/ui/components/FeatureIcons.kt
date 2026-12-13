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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Icons of the feature grid. Drawn with Canvas on a 24 x 24 grid, so no image assets are needed. */
enum class FeatureIcon {
    Auto, Tune, Harmony, Eq, Reverb, Gate, Compressor, Mixer, Sfx, Presets, Record, Backing, Device, Settings,
    Power, Fullscreen, Pip, Back, Close, Plus, Minus,
}

@Composable
fun FeatureGlyph(
    icon: FeatureIcon,
    tint: Color,
    modifier: Modifier = Modifier,
    glyphSize: Dp = 28.dp,
) {
    Canvas(modifier.size(glyphSize)) { drawFeatureIcon(icon, tint) }
}

private fun DrawScope.drawFeatureIcon(icon: FeatureIcon, color: Color) {
    val u = size.minDimension / 24f
    val line = Stroke(width = 2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * u, y * u)

    when (icon) {
        FeatureIcon.Auto -> {
            drawPath(star(12f, 12f, 9.5f, 2.6f, u), color)
            drawPath(star(19.5f, 4.8f, 3.4f, 1f, u), color)
            drawPath(star(4.6f, 19.2f, 2.8f, 0.9f, u), color)
        }

        FeatureIcon.Tune -> {
            drawCircle(color, radius = 3.4f * u, center = o(8.5f, 17.5f))
            drawLine(color, o(11.6f, 17.2f), o(11.6f, 4.5f), strokeWidth = 2.2f * u, cap = StrokeCap.Round)
            val flag = Path().apply {
                moveTo(11.6f * u, 4.5f * u)
                cubicTo(14f * u, 6f * u, 17.5f * u, 6.5f * u, 18.5f * u, 10.5f * u)
            }
            drawPath(flag, color, style = line)
        }

        FeatureIcon.Harmony -> {
            drawLine(color, o(5.5f, 17f), o(12f, 12f), strokeWidth = 1.6f * u, cap = StrokeCap.Round)
            drawLine(color, o(12f, 12f), o(18.5f, 7f), strokeWidth = 1.6f * u, cap = StrokeCap.Round)
            drawCircle(color, radius = 3f * u, center = o(5.5f, 17f))
            drawCircle(color, radius = 3f * u, center = o(12f, 12f))
            drawCircle(color, radius = 3f * u, center = o(18.5f, 7f))
        }

        FeatureIcon.Eq -> {
            val xs = floatArrayOf(5.5f, 12f, 18.5f)
            val ys = floatArrayOf(14f, 8f, 12f)
            for (i in xs.indices) {
                drawLine(color.copy(alpha = 0.55f), o(xs[i], 3.5f), o(xs[i], 20.5f), strokeWidth = 1.8f * u, cap = StrokeCap.Round)
                drawRoundRect(
                    color,
                    topLeft = o(xs[i] - 3f, ys[i] - 1.9f),
                    size = Size(6f * u, 3.8f * u),
                    cornerRadius = CornerRadius(1.4f * u),
                )
            }
        }

        FeatureIcon.Reverb -> {
            drawCircle(color, radius = 2f * u, center = o(5.5f, 12f))
            val radii = floatArrayOf(5.5f, 9f, 12.5f)
            for ((index, r) in radii.withIndex()) {
                drawArc(
                    color = color.copy(alpha = 1f - index * 0.22f),
                    startAngle = -52f,
                    sweepAngle = 104f,
                    useCenter = false,
                    topLeft = o(5.5f - r, 12f - r),
                    size = Size(2f * r * u, 2f * r * u),
                    style = line,
                )
            }
        }

        FeatureIcon.Gate -> {
            val wave = Path().apply {
                moveTo(2f * u, 12f * u)
                lineTo(4f * u, 11f * u)
                lineTo(6f * u, 13f * u)
                lineTo(8f * u, 12f * u)
                lineTo(10f * u, 12f * u)
                lineTo(11.5f * u, 4.5f * u)
                lineTo(14f * u, 19.5f * u)
                lineTo(16f * u, 6f * u)
                lineTo(18f * u, 17f * u)
                lineTo(19.5f * u, 12f * u)
                lineTo(22f * u, 12f * u)
            }
            drawPath(wave, color, style = line)
            drawLine(color.copy(alpha = 0.5f), o(9f, 3f), o(9f, 21f), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
        }

        FeatureIcon.Compressor -> {
            drawLine(color, o(12f, 2.5f), o(12f, 9f), strokeWidth = 2.2f * u, cap = StrokeCap.Round)
            drawPath(triangle(12f, 11.2f, 8f, 6.6f, 16f, 6.6f, u), color)
            drawLine(color, o(12f, 21.5f), o(12f, 15f), strokeWidth = 2.2f * u, cap = StrokeCap.Round)
            drawPath(triangle(12f, 12.8f, 8f, 17.4f, 16f, 17.4f, u), color)
            drawLine(color.copy(alpha = 0.55f), o(3f, 12f), o(21f, 12f), strokeWidth = 1.6f * u, cap = StrokeCap.Round)
        }

        FeatureIcon.Mixer -> {
            val lefts = floatArrayOf(4f, 10.2f, 16.4f)
            val tops = floatArrayOf(10f, 4.5f, 13f)
            for (i in lefts.indices) {
                drawRoundRect(
                    color.copy(alpha = 0.3f),
                    topLeft = o(lefts[i], 3.5f),
                    size = Size(3.6f * u, 17f * u),
                    cornerRadius = CornerRadius(1.8f * u),
                )
                drawRoundRect(
                    color,
                    topLeft = o(lefts[i], tops[i]),
                    size = Size(3.6f * u, (20.5f - tops[i]) * u),
                    cornerRadius = CornerRadius(1.8f * u),
                )
            }
        }

        FeatureIcon.Sfx -> {
            val bolt = Path().apply {
                moveTo(13.5f * u, 1.8f * u)
                lineTo(5f * u, 13.2f * u)
                lineTo(11f * u, 13.2f * u)
                lineTo(9.8f * u, 22.2f * u)
                lineTo(19f * u, 10f * u)
                lineTo(13f * u, 10f * u)
                close()
            }
            drawPath(bolt, color)
        }

        FeatureIcon.Presets -> {
            val lefts = floatArrayOf(3.5f, 13.5f)
            val alphas = floatArrayOf(1f, 0.6f, 0.6f, 1f)
            var n = 0
            for (row in 0..1) {
                for (col in 0..1) {
                    drawRoundRect(
                        color.copy(alpha = alphas[n]),
                        topLeft = o(lefts[col], lefts[row]),
                        size = Size(7f * u, 7f * u),
                        cornerRadius = CornerRadius(2f * u),
                    )
                    n++
                }
            }
        }

        FeatureIcon.Record -> {
            drawCircle(color, radius = 9f * u, center = o(12f, 12f), style = Stroke(width = 2f * u))
            drawCircle(color, radius = 5.2f * u, center = o(12f, 12f))
        }

        FeatureIcon.Backing -> {
            drawRoundRect(
                color,
                topLeft = o(2.5f, 4.5f),
                size = Size(19f * u, 15f * u),
                cornerRadius = CornerRadius(4f * u),
                style = Stroke(width = 2f * u),
            )
            drawPath(triangle(15.5f, 12f, 10f, 8.4f, 10f, 15.6f, u), color)
        }

        FeatureIcon.Device -> {
            drawArc(
                color = color,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = o(4.5f, 4f),
                size = Size(15f * u, 15f * u),
                style = line,
            )
            drawRoundRect(color, topLeft = o(2.8f, 12.5f), size = Size(4.4f * u, 8f * u), cornerRadius = CornerRadius(2f * u))
            drawRoundRect(color, topLeft = o(16.8f, 12.5f), size = Size(4.4f * u, 8f * u), cornerRadius = CornerRadius(2f * u))
        }

        FeatureIcon.Settings -> {
            drawCircle(color, radius = 3.8f * u, center = o(12f, 12f), style = Stroke(width = 2.2f * u))
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                drawLine(
                    color,
                    o(12f + 7f * cos(a), 12f + 7f * sin(a)),
                    o(12f + 10f * cos(a), 12f + 10f * sin(a)),
                    strokeWidth = 3f * u,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(color, radius = 6.4f * u, center = o(12f, 12f), style = Stroke(width = 2f * u))
        }

        FeatureIcon.Power -> {
            drawArc(
                color = color,
                startAngle = -55f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = o(4f, 4.6f),
                size = Size(16f * u, 16f * u),
                style = Stroke(width = 2.4f * u, cap = StrokeCap.Round),
            )
            drawLine(color, o(12f, 2.5f), o(12f, 11.5f), strokeWidth = 2.6f * u, cap = StrokeCap.Round)
        }

        FeatureIcon.Fullscreen -> {
            val c = 7f
            drawPath(corner(3f, 3f, c, 1, 1, u), color, style = line)
            drawPath(corner(21f, 3f, c, -1, 1, u), color, style = line)
            drawPath(corner(3f, 21f, c, 1, -1, u), color, style = line)
            drawPath(corner(21f, 21f, c, -1, -1, u), color, style = line)
        }

        FeatureIcon.Pip -> {
            drawRoundRect(
                color,
                topLeft = o(2.5f, 4.5f),
                size = Size(19f * u, 15f * u),
                cornerRadius = CornerRadius(3f * u),
                style = Stroke(width = 2f * u),
            )
            drawRoundRect(color, topLeft = o(12f, 11.5f), size = Size(7.5f * u, 5.5f * u), cornerRadius = CornerRadius(1.5f * u))
        }

        FeatureIcon.Back -> {
            val arrow = Path().apply {
                moveTo(14.5f * u, 4.5f * u)
                lineTo(7f * u, 12f * u)
                lineTo(14.5f * u, 19.5f * u)
            }
            drawPath(arrow, color, style = Stroke(width = 2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        FeatureIcon.Close -> {
            drawLine(color, o(5.5f, 5.5f), o(18.5f, 18.5f), strokeWidth = 2.6f * u, cap = StrokeCap.Round)
            drawLine(color, o(18.5f, 5.5f), o(5.5f, 18.5f), strokeWidth = 2.6f * u, cap = StrokeCap.Round)
        }

        FeatureIcon.Plus -> {
            drawLine(color, o(5f, 12f), o(19f, 12f), strokeWidth = 2.8f * u, cap = StrokeCap.Round)
            drawLine(color, o(12f, 5f), o(12f, 19f), strokeWidth = 2.8f * u, cap = StrokeCap.Round)
        }

        FeatureIcon.Minus -> {
            drawLine(color, o(5f, 12f), o(19f, 12f), strokeWidth = 2.8f * u, cap = StrokeCap.Round)
        }
    }
}

private fun star(cx: Float, cy: Float, outer: Float, inner: Float, u: Float): Path {
    val path = Path()
    for (i in 0 until 8) {
        val r = if (i % 2 == 0) outer else inner
        val a = (-90f + i * 45f) * PI.toFloat() / 180f
        val x = (cx + r * cos(a)) * u
        val y = (cy + r * sin(a)) * u
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

private fun triangle(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, u: Float): Path =
    Path().apply {
        moveTo(x1 * u, y1 * u)
        lineTo(x2 * u, y2 * u)
        lineTo(x3 * u, y3 * u)
        close()
    }

private fun corner(x: Float, y: Float, length: Float, dx: Int, dy: Int, u: Float): Path =
    Path().apply {
        moveTo((x + dx * length) * u, y * u)
        lineTo(x * u, y * u)
        lineTo(x * u, (y + dy * length) * u)
    }
