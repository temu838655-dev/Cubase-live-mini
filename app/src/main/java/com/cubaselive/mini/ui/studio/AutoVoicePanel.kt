package com.cubaselive.mini.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.AutoVoiceAnalyzer
import com.cubaselive.mini.audio.AutoVoiceFailure
import com.cubaselive.mini.audio.AutoVoiceUi
import com.cubaselive.mini.audio.MicHealth
import com.cubaselive.mini.audio.NoteNames
import com.cubaselive.mini.audio.SingerStyle
import com.cubaselive.mini.audio.TunerParams
import com.cubaselive.mini.ui.components.GhostButton
import com.cubaselive.mini.ui.components.InlineMessage
import com.cubaselive.mini.ui.components.PrimaryButton
import com.cubaselive.mini.ui.components.StudioChip
import com.cubaselive.mini.ui.components.StudioPanel
import com.cubaselive.mini.ui.components.SwitchRow
import com.cubaselive.mini.ui.components.Tone
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import kotlinx.coroutines.flow.StateFlow

/** One-tap assistant: listens to the singer for a few seconds and tunes the whole rack to that voice. */
@Composable
fun AutoVoicePanel(
    ui: StateFlow<AutoVoiceUi>,
    micHealth: StateFlow<MicHealth>,
    engineRunning: Boolean,
    tuner: TunerParams,
    onStartEngine: () -> Unit,
    onStart: (SingerStyle) -> Unit,
    onCancel: () -> Unit,
    onStyle: (SingerStyle) -> Unit,
    onToggleTune: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by ui.collectAsStateWithLifecycle()
    val health by micHealth.collectAsStateWithLifecycle()
    var styleName by rememberSaveable { mutableStateOf(SingerStyle.Singer.name) }
    val chosen = remember(styleName) { SingerStyle.entries.firstOrNull { it.name == styleName } ?: SingerStyle.Singer }
    val listening = state is AutoVoiceUi.Listening

    StudioPanel(UiText.FEATURE_AUTO, modifier, accent = Studio.Accent) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (val s = state) {
                is AutoVoiceUi.Listening -> ListeningView(s, onCancel)
                is AutoVoiceUi.Done -> DoneView(s, keyName = s.keyName)
                is AutoVoiceUi.Failed -> FailedView(s, onRetry = { if (s.reason == AutoVoiceFailure.EngineOff) onStartEngine() else onStart(chosen) })
                AutoVoiceUi.Idle -> Text(UiText.AUTO_INTRO, style = Studio.BodyDim)
            }

            if (!listening) {
                if (health == MicHealth.NoSignal) {
                    InlineMessage(text = UiText.MIC_NO_SIGNAL, tone = Tone.Danger)
                } else if (health == MicHealth.Retrying) {
                    InlineMessage(text = UiText.MIC_RETRYING, tone = Tone.Warning)
                }

                Text(UiText.AUTO_STYLE, style = Studio.Heading)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SingerStyle.entries.forEach { style ->
                        StudioChip(
                            label = style.label,
                            selected = chosen == style,
                            onClick = {
                                styleName = style.name
                                if (tuner.correct) onStyle(style)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(chosen.hint, style = Studio.BodyDim)

                if (engineRunning) {
                    PrimaryButton(
                        text = if (state is AutoVoiceUi.Idle) UiText.AUTO_START else UiText.AUTO_AGAIN,
                        onClick = { onStart(chosen) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    InlineMessage(
                        text = UiText.AUTO_NEEDS_ENGINE,
                        tone = Tone.Warning,
                        actionLabel = UiText.AUTO_START_ENGINE,
                        onAction = onStartEngine,
                    )
                }

                SwitchRow(
                    title = UiText.AUTO_TUNE_SWITCH,
                    subtitle = UiText.AUTO_TUNE_SWITCH_SUB,
                    checked = tuner.correct,
                    onCheckedChange = onToggleTune,
                )
            }
        }
    }
}

@Composable
private fun ListeningView(state: AutoVoiceUi.Listening, onCancel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(UiText.AUTO_LISTENING, style = Studio.Body)
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = Studio.Accent,
            trackColor = Studio.SurfaceTop,
        )
        Text(
            UiText.autoProgress(state.progress * AutoVoiceAnalyzer.LISTEN_SECONDS, AutoVoiceAnalyzer.LISTEN_SECONDS),
            style = Studio.Value,
        )
        GhostButton(text = UiText.AUTO_CANCEL, onClick = onCancel, color = Studio.TextSecondary)
    }
}

@Composable
private fun DoneView(state: AutoVoiceUi.Done, keyName: String?) {
    val plan = state.plan
    val lines = listOfNotNull(
        UiText.autoVoiceLine(plan.voiceLabel, NoteNames.note(plan.lowNote), NoteNames.note(plan.highNote)),
        UiText.autoGainLine(plan.inputGainDb),
        UiText.autoGateLine(plan.gateThresholdDb),
        keyName?.let { UiText.autoKeyLine(it) },
        UiText.autoStyleLine(state.style.label),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(UiText.AUTO_DONE_TITLE, style = Studio.Body.copy(color = Studio.Accent))
        lines.forEach { line ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(8.dp).background(Studio.Accent, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(line, style = Studio.Body)
            }
        }
        if (plan.micWasWeak) InlineMessage(text = UiText.AUTO_MIC_WEAK, tone = Tone.Warning)
        if (keyName == null) InlineMessage(text = UiText.AUTO_KEY_PENDING, tone = Tone.Info)
    }
}

@Composable
private fun FailedView(state: AutoVoiceUi.Failed, onRetry: () -> Unit) {
    val text = when (state.reason) {
        AutoVoiceFailure.NoSignal -> UiText.AUTO_FAIL_NO_SIGNAL
        AutoVoiceFailure.NoVoice -> UiText.AUTO_FAIL_NO_VOICE
        AutoVoiceFailure.EngineOff -> UiText.AUTO_FAIL_ENGINE_OFF
    }
    InlineMessage(
        text = text,
        tone = Tone.Warning,
        title = UiText.AUTO_FAIL_TITLE,
        actionLabel = if (state.reason == AutoVoiceFailure.EngineOff) UiText.AUTO_START_ENGINE else UiText.RETRY,
        onAction = onRetry,
    )
}
