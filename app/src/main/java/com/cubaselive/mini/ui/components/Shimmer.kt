package com.cubaselive.mini.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio

/** Skeleton block. Animated sweep normally, a static block in Low-End Mode. */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(16.dp)) {
    if (LocalLowEnd.current) {
        Box(modifier.clip(shape).background(Studio.SurfaceHigh))
    } else {
        val transition = rememberInfiniteTransition(label = "shimmer")
        val progress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1300, easing = LinearEasing)),
            label = "shimmerProgress",
        )
        Box(
            modifier
                .clip(shape)
                .drawBehind {
                    drawRect(Studio.SurfaceHigh)
                    val w = size.width
                    val x = -w + progress * 3f * w
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, Color(0x26FFFFFF), Color.Transparent),
                            startX = x,
                            endX = x + w,
                        ),
                        topLeft = Offset.Zero,
                    )
                },
        )
    }
}
