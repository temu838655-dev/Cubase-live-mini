package com.cubaselive.mini.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText

/** Full-width empty / error / permission state: illustration, message and one or two actions. */
@Composable
fun StatePlaceholder(
    glyph: Glyph,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Studio.Accent,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Illustration(glyph = glyph, tint = tint)
        Spacer(Modifier.height(20.dp))
        Text(title, style = Studio.Title.copy(fontSize = 20.sp), textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(message, style = Studio.BodyDim, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
        Spacer(Modifier.height(24.dp))
        PrimaryButton(
            text = actionLabel,
            onClick = onAction,
            modifier = Modifier.widthIn(min = 220.dp),
            container = tint,
        )
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(Modifier.height(12.dp))
            GhostButton(
                text = secondaryLabel,
                onClick = onSecondary,
                modifier = Modifier.widthIn(min = 220.dp),
                color = Studio.TextSecondary,
            )
        }
    }
}

/** Skeleton of the Studio screen while devices and permissions are being checked. */
@Composable
fun StudioSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .semantics { contentDescription = UiText.LOADING },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ShimmerBox(Modifier.fillMaxWidth().height(250.dp))
        ShimmerBox(Modifier.fillMaxWidth().height(110.dp))
        ShimmerBox(Modifier.fillMaxWidth().height(170.dp))
        ShimmerBox(Modifier.fillMaxWidth().height(170.dp))
    }
}
