package com.cubaselive.mini.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio

private val TileDark = Color(0xFF0D0E12)

/**
 * A raised, glossy tile with a round "button" holding the icon. [active] lights the LED in the corner
 * (for example Auto-Tune is on). Flat in Low-End Mode.
 */
@Composable
fun FeatureTile(
    title: String,
    icon: FeatureIcon,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateText: String? = null,
) {
    val lowEnd = LocalLowEnd.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(22.dp)
    val state = stateText ?: if (active) "Đang bật" else "Đang tắt"

    val raised = if (lowEnd) {
        Modifier
            .background(Studio.SurfaceHigh, shape)
            .border(1.dp, Studio.Outline, shape)
    } else {
        Modifier
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = accent.copy(alpha = 0.35f),
                spotColor = accent.copy(alpha = 0.55f),
            )
            .background(Brush.verticalGradient(listOf(Color(0xFF2B303E), Color(0xFF161820))), shape)
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x08FFFFFF))),
                shape,
            )
    }

    Box(
        modifier
            .heightIn(min = 112.dp)
            .pressScale(source, 0.93f)
            .then(raised)
            .clip(shape)
            .semantics(mergeDescendants = true) {
                contentDescription = title
                stateDescription = state
            }
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (!lowEnd) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(Brush.verticalGradient(listOf(Color(0x1FFFFFFF), Color.Transparent))),
            )
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(8.dp)
                .background(if (active) accent else Studio.TextDisabled.copy(alpha = 0.5f), CircleShape),
        )
        Column(
            Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconKnob(icon = icon, accent = accent)
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = Studio.Label.copy(color = Studio.TextPrimary, fontSize = 13.sp),
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

/** The round glossy button with a feature icon in it. */
@Composable
fun IconKnob(
    icon: FeatureIcon,
    accent: Color,
    modifier: Modifier = Modifier,
    knobSize: Dp = 54.dp,
) {
    val lowEnd = LocalLowEnd.current
    val bright = lerp(accent, Color.White, 0.38f)
    val deep = lerp(accent, Color.Black, 0.38f)
    Box(
        modifier
            .size(knobSize)
            .drawBehind {
                if (lowEnd) {
                    drawCircle(accent)
                } else {
                    drawCircle(
                        Brush.radialGradient(
                            colors = listOf(bright, accent, deep),
                            center = Offset(size.width * 0.35f, size.height * 0.28f),
                            radius = size.width * 0.95f,
                        ),
                    )
                }
            }
            .border(1.5.dp, Brush.verticalGradient(listOf(Color(0x99FFFFFF), Color(0x22000000))), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        FeatureGlyph(icon = icon, tint = TileDark, glyphSize = knobSize * 0.5f)
    }
}
