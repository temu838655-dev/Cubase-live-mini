package com.cubaselive.mini.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio

/** One SFX pad. Fires on touch-down (not on release) so a live performer gets the lowest possible delay. */
@Composable
fun SfxPadButton(
    emoji: String,
    label: String,
    tint: Color,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lowEnd = LocalLowEnd.current
    val haptics = LocalHapticFeedback.current
    val latestTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)

    val fill by animateColorAsState(
        targetValue = if (pressed) tint.copy(alpha = 0.38f) else tint.copy(alpha = 0.12f),
        animationSpec = tween(durationMillis = if (lowEnd) 0 else 90),
        label = "padFill",
    )

    Box(
        modifier
            .heightIn(min = 56.dp)
            .aspectRatio(1f)
            .graphicsLayer {
                val s = if (pressed && !lowEnd) 0.93f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(fill)
            .border(1.dp, tint.copy(alpha = if (pressed) 0.9f else 0.4f), shape)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(label = "Phát $label") {
                    latestTrigger()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestTrigger()
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(emoji, fontSize = 24.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(2.dp))
            Text(label, style = Studio.Label.copy(fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/** A pad tile that only reacts to a normal tap: used for adding or editing a custom sound. */
@Composable
fun SfxSlotTile(
    symbol: String,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .heightIn(min = 56.dp)
            .aspectRatio(1f)
            .clip(shape)
            .background(tint.copy(alpha = if (filled) 0.12f else 0.04f))
            .border(1.dp, tint.copy(alpha = if (filled) 0.4f else 0.25f), shape)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(symbol, fontSize = 24.sp, textAlign = TextAlign.Center, color = tint)
            Spacer(Modifier.height(2.dp))
            Text(label, style = Studio.Label.copy(fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/** A compact round pad for the full-screen video. Fires on touch-down like [SfxPadButton]. */
@Composable
fun SfxRoundPad(
    emoji: String,
    label: String,
    tint: Color,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lowEnd = LocalLowEnd.current
    val haptics = LocalHapticFeedback.current
    val latestTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier
            .size(48.dp)
            .graphicsLayer {
                val s = if (pressed && !lowEnd) 0.9f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(tint.copy(alpha = if (pressed) 0.45f else 0.16f))
            .border(1.dp, tint.copy(alpha = if (pressed) 0.9f else 0.5f), CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(label = "Phát $label") {
                    latestTrigger()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestTrigger()
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, fontSize = 22.sp, textAlign = TextAlign.Center)
    }
}
