package com.cubaselive.mini.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio

/** Slight scale-down while pressed. Skipped in Low-End Mode. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressedScale: Float = 0.96f): Modifier {
    val lowEnd = LocalLowEnd.current
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !lowEnd) pressedScale else 1f,
        animationSpec = tween(durationMillis = 90),
        label = "pressScale",
    )
    return if (lowEnd) {
        this
    } else {
        this.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    container: Color = Studio.Accent,
    contentColor: Color = Studio.Bg,
) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .heightIn(min = 52.dp)
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(
                if (LocalLowEnd.current) {
                    Brush.verticalGradient(listOf(container, container))
                } else {
                    Brush.verticalGradient(listOf(container, container.copy(alpha = 0.78f)))
                },
            )
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = contentColor,
                strokeWidth = 2.5.dp,
            )
        } else {
            Text(text, style = Studio.Button.copy(color = contentColor), textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Studio.Accent,
) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .border(1.dp, color.copy(alpha = 0.6f), shape)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Studio.Button.copy(color = color, fontSize = 14.sp), textAlign = TextAlign.Center)
    }
}

@Composable
fun StudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { stateDescription = if (selected) "Đã chọn" else "Chưa chọn" }
            .clip(shape)
            .background(if (selected) Studio.Accent.copy(alpha = 0.16f) else Studio.SurfaceHigh)
            .border(1.dp, if (selected) Studio.Accent else Studio.Outline, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = Studio.Label.copy(color = if (selected) Studio.Accent else Studio.TextSecondary, fontSize = 13.sp),
            maxLines = 1,
        )
    }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Studio.Body)
            if (subtitle != null) Text(subtitle, style = Studio.BodyDim)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = studioSwitchColors(),
        )
    }
}

@Composable
private fun studioSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Studio.Bg,
    checkedTrackColor = Studio.Accent,
    uncheckedThumbColor = Studio.TextSecondary,
    uncheckedTrackColor = Studio.SurfaceTop,
    uncheckedBorderColor = Studio.OutlineStrong,
)

/** Compact on/off switch for panel headers. */
@Composable
fun PanelSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.semantics { contentDescription = description },
        colors = studioSwitchColors(),
    )
}

@Composable
fun StudioSlider(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    accent: Color = Studio.Accent,
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Studio.Label, modifier = Modifier.weight(1f))
            Text(valueText, style = Studio.Value)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier
                .heightIn(min = 44.dp)
                .semantics { contentDescription = label; stateDescription = valueText },
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Studio.SurfaceTop,
            ),
        )
    }
}

enum class Tone(val color: Color) {
    Info(Studio.Violet),
    Warning(Studio.Warning),
    Danger(Studio.Danger),
}

/** Inline banner for advice and errors, with an optional primary and secondary action. */
@Composable
fun InlineMessage(
    text: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.Info,
    title: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tone.color.copy(alpha = 0.10f))
            .border(1.dp, tone.color.copy(alpha = 0.45f), shape)
            .padding(14.dp),
    ) {
        if (title != null) {
            Text(title, style = Studio.Body.copy(color = tone.color))
            Spacer(Modifier.height(4.dp))
        }
        Text(text, style = Studio.BodyDim.copy(color = Studio.TextPrimary))
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(actionLabel, onAction, color = tone.color)
                if (secondaryLabel != null && onSecondary != null) {
                    GhostButton(secondaryLabel, onSecondary, color = Studio.TextSecondary)
                }
            }
        }
    }
}

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tint: Color = Studio.TextPrimary,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(Studio.SurfaceHigh)
            .border(1.dp, Studio.Outline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
    ) {
        Text(label, style = Studio.Label.copy(fontSize = 10.sp), maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(value, style = Studio.BigValue.copy(color = tint, fontSize = 18.sp), maxLines = 1)
    }
}
