package com.cubaselive.mini.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.ui.components.GhostButton
import com.cubaselive.mini.ui.components.InlineMessage
import com.cubaselive.mini.ui.components.PrimaryButton
import com.cubaselive.mini.ui.components.ShimmerBox
import com.cubaselive.mini.ui.components.StudioPanel
import com.cubaselive.mini.ui.components.SwitchRow
import com.cubaselive.mini.ui.components.Tone
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lowEnd by vm.lowEnd.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val exporting by vm.exporting.collectAsStateWithLifecycle()
    val exportFailed by vm.exportFailed.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(vm) {
        vm.shareIntents.collect { context.startActivity(it) }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Studio.Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Studio.SurfaceHigh)
                    .clickable(role = Role.Button, onClickLabel = UiText.BACK, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", fontSize = 26.sp, color = Studio.TextPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Text(UiText.SETTINGS, style = Studio.Title)
        }

        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                StudioPanel(UiText.SET_PERFORMANCE) {
                    SwitchRow(
                        title = UiText.SET_LOW_END_TITLE,
                        subtitle = UiText.SET_LOW_END_SUBTITLE,
                        checked = lowEnd,
                        onCheckedChange = { vm.setLowEnd(it) },
                    )
                }

                StudioPanel(UiText.SET_LOG, accent = Studio.Warning) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(UiText.SET_LOG_DESC, style = Studio.BodyDim)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton(
                                text = UiText.EXPORT_LOG,
                                onClick = { vm.exportLog() },
                                loading = exporting,
                            )
                            GhostButton(
                                text = UiText.SET_REFRESH,
                                onClick = { vm.refreshLog() },
                                color = Studio.TextSecondary,
                            )
                        }
                        if (exportFailed) {
                            InlineMessage(
                                text = UiText.SET_EXPORT_FAILED,
                                tone = Tone.Danger,
                                actionLabel = UiText.RETRY,
                                onAction = { vm.exportLog() },
                            )
                        }
                        LogViewer(log = log, onRetry = { vm.refreshLog() })
                    }
                }

                StudioPanel(UiText.SET_DEVICE, accent = Studio.Violet) {
                    SelectionContainer {
                        Text(vm.deviceInfo, style = Studio.Value.copy(fontSize = 11.sp, lineHeight = 16.sp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LogViewer(log: LogUi, onRetry: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    when (log) {
        LogUi.Loading -> ShimmerBox(Modifier.fillMaxWidth().height(160.dp), shape)
        LogUi.Empty -> Text(UiText.SET_LOG_EMPTY, style = Studio.BodyDim)
        LogUi.Failed -> InlineMessage(
            text = UiText.SET_LOG_ERROR,
            tone = Tone.Danger,
            actionLabel = UiText.RETRY,
            onAction = onRetry,
        )
        is LogUi.Loaded -> {
            val scroll = rememberScrollState()
            LaunchedEffect(log) {
                snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .clip(shape)
                    .background(Studio.Bg)
                    .border(1.dp, Studio.Outline, shape)
                    .verticalScroll(scroll)
                    .padding(12.dp),
            ) {
                SelectionContainer {
                    Text(log.text, style = Studio.Value.copy(fontSize = 10.sp, lineHeight = 14.sp))
                }
            }
        }
    }
}
