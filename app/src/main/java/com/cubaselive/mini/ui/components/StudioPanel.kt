package com.cubaselive.mini.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio

/** Glass-style card with an accent dot and an optional control on the right of the header. */
@Composable
fun StudioPanel(
    title: String,
    modifier: Modifier = Modifier,
    accent: Color = Studio.Accent,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lowEnd = LocalLowEnd.current
    val shape = RoundedCornerShape(22.dp)
    val surface = if (lowEnd) {
        Modifier
            .background(Studio.Surface, shape)
            .border(1.dp, Studio.Outline, shape)
    } else {
        Modifier
            .background(Brush.verticalGradient(listOf(Color(0xFF1C1F28), Color(0xFF13151B))), shape)
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x0FFFFFFF))),
                shape,
            )
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(surface)
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.size(8.dp).background(accent, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(
                text = title.uppercase(),
                style = Studio.Heading,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke(this)
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}
