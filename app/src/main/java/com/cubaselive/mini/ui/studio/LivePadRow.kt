package com.cubaselive.mini.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cubaselive.mini.ui.components.SfxPadButton
import com.cubaselive.mini.ui.components.SfxRoundPad
import com.cubaselive.mini.ui.components.SfxSlotTile
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText

private val PadWidth = 64.dp

/**
 * The always-visible strip of live-stream pads (laugh, applause, cheer...). While the engine is off
 * the pads cannot make sound, so the strip becomes a one-tap prompt to turn the mic on.
 */
@Composable
fun LivePadRow(
    enabled: Boolean,
    busy: Boolean,
    onTrigger: (Int) -> Unit,
    onStop: () -> Unit,
    onOpenAll: () -> Unit,
    onEnable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!enabled) {
        LivePadsOff(busy = busy, onEnable = onEnable, modifier = modifier)
        return
    }
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SfxSlotTile(
            symbol = "■",
            label = UiText.SFX_STOP,
            tint = Studio.Danger,
            filled = true,
            onClick = onStop,
            modifier = Modifier.width(PadWidth),
        )
        LazyRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(SfxCatalog.quick, key = { it.slot }) { pad ->
                SfxPadButton(
                    emoji = pad.emoji,
                    label = pad.name,
                    tint = pad.category.tint,
                    onTrigger = { onTrigger(pad.slot) },
                    modifier = Modifier.width(PadWidth),
                )
            }
            item(key = "all") {
                SfxSlotTile(
                    symbol = "⋯",
                    label = UiText.SFX_ALL,
                    tint = Studio.TextSecondary,
                    onClick = onOpenAll,
                    modifier = Modifier.width(PadWidth),
                )
            }
        }
    }
}

@Composable
private fun LivePadsOff(busy: Boolean, onEnable: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(Studio.Warning.copy(alpha = 0.08f), shape)
            .border(1.dp, Studio.Warning.copy(alpha = 0.3f), shape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onEnable)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("🎭", fontSize = 22.sp)
        Text(
            text = if (busy) UiText.PADS_STARTING else UiText.PADS_OFF,
            style = Studio.BodyDim.copy(color = Studio.TextPrimary),
            modifier = Modifier.weight(1f),
        )
        if (!busy) Text(UiText.PADS_ENABLE, style = Studio.Label.copy(color = Studio.Warning))
    }
}

/** A thin column of round pads over the full-screen video, away from YouTube's own controls. */
@Composable
fun FullscreenPads(onTrigger: (Int) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier
            .background(Color(0xCC0D0E12), shape)
            .border(1.dp, Color(0x33FFFFFF), shape)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (pad in SfxCatalog.fullscreen) {
            SfxRoundPad(
                emoji = pad.emoji,
                label = pad.name,
                tint = pad.category.tint,
                onTrigger = { onTrigger(pad.slot) },
            )
        }
    }
}
