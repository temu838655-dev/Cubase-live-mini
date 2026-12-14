package com.cubaselive.mini.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.AudioDeviceItem
import com.cubaselive.mini.audio.CompressorParams
import com.cubaselive.mini.audio.EngineInfo
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.GateParams
import com.cubaselive.mini.audio.Meters
import com.cubaselive.mini.audio.MixerState
import com.cubaselive.mini.audio.ProbeFailure
import com.cubaselive.mini.audio.RecordFormat
import com.cubaselive.mini.audio.RecordingResult
import com.cubaselive.mini.audio.RoutingAdvice
import com.cubaselive.mini.ui.components.DevicePicker
import com.cubaselive.mini.ui.components.GhostButton
import com.cubaselive.mini.ui.components.InlineMessage
import com.cubaselive.mini.ui.components.Knob
import com.cubaselive.mini.ui.components.LevelMeter
import com.cubaselive.mini.ui.components.PanelSwitch
import com.cubaselive.mini.ui.components.PrimaryButton
import com.cubaselive.mini.ui.components.ReductionMeter
import com.cubaselive.mini.ui.components.SfxPadButton
import com.cubaselive.mini.ui.components.SfxSlotTile
import com.cubaselive.mini.ui.components.StatTile
import com.cubaselive.mini.ui.components.StudioChip
import com.cubaselive.mini.ui.components.StudioPanel
import com.cubaselive.mini.ui.components.StudioSlider
import com.cubaselive.mini.ui.components.SwitchRow
import com.cubaselive.mini.ui.components.Tone
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File

// ---- header ----

@Composable
fun StudioHeader(
    status: EngineStatus,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(UiText.APP_TITLE, style = Studio.Title, modifier = Modifier.weight(1f))
        StatusChip(status)
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Studio.SurfaceHigh)
                .clickable(role = Role.Button, onClickLabel = UiText.SETTINGS, onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) {
            Text("⚙", fontSize = 20.sp, color = Studio.TextSecondary)
        }
    }
}

@Composable
fun StatusChip(status: EngineStatus, modifier: Modifier = Modifier) {
    val (label, color) = when (status) {
        EngineStatus.Stopped -> UiText.STATUS_STOPPED to Studio.TextSecondary
        EngineStatus.Starting -> UiText.STATUS_STARTING to Studio.Warning
        EngineStatus.Running -> UiText.STATUS_LIVE to Studio.Accent
        EngineStatus.Restarting -> UiText.STATUS_RESTARTING to Studio.Warning
        EngineStatus.Error -> UiText.STATUS_ERROR to Studio.Danger
    }
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .clip(shape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.5f), shape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color = color)
        Spacer(Modifier.width(8.dp))
        Text(label, style = Studio.Label.copy(color = color, fontSize = 11.sp))
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        Modifier
            .size(8.dp)
            .background(color, CircleShape),
    )
}

// ---- advice ----

@Composable
fun AdviceBanners(advice: List<RoutingAdvice>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        advice.forEach {
            val text = when (it) {
                RoutingAdvice.SpeakerFeedback -> UiText.ADVICE_SPEAKER
                RoutingAdvice.BluetoothLatency -> UiText.ADVICE_BLUETOOTH
            }
            InlineMessage(text = text, tone = Tone.Warning)
        }
    }
}

// ---- engine ----

@Composable
fun EnginePanel(
    inputs: List<AudioDeviceItem>,
    outputs: List<AudioDeviceItem>,
    selectedInput: AudioDeviceItem?,
    selectedOutput: AudioDeviceItem?,
    status: EngineStatus,
    busy: Boolean,
    startError: String?,
    engineError: String?,
    recording: Boolean,
    suggestLowEnd: Boolean,
    probe: ProbeUi,
    info: StateFlow<EngineInfo>,
    onSelectInput: (AudioDeviceItem) -> Unit,
    onSelectOutput: (AudioDeviceItem) -> Unit,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    onProbe: () -> Unit,
    onEnableLowEnd: () -> Unit,
    onDismissLowEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val running = status == EngineStatus.Running
    val active = running || status == EngineStatus.Restarting
    val working = busy || status == EngineStatus.Starting
    StudioPanel(UiText.PANEL_ENGINE, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DevicePicker(UiText.INPUT_LABEL, inputs, selectedInput, onSelectInput, enabled = !working)
            DevicePicker(UiText.OUTPUT_LABEL, outputs, selectedOutput, onSelectOutput, enabled = !working)

            PrimaryButton(
                text = if (active) UiText.STOP else UiText.START,
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth(),
                enabled = selectedInput != null,
                loading = working,
                container = if (active) Studio.Danger else Studio.Accent,
                contentColor = if (active) Color.White else Studio.Bg,
            )

            when {
                startError != null -> InlineMessage(
                    text = startError,
                    tone = Tone.Danger,
                    title = UiText.START_FAILED_TITLE,
                    actionLabel = UiText.RETRY,
                    onAction = onRetry,
                )
                status == EngineStatus.Error -> InlineMessage(
                    text = engineError ?: "",
                    tone = Tone.Danger,
                    title = UiText.ENGINE_ERROR_TITLE,
                    actionLabel = UiText.RETRY,
                    onAction = onRetry,
                )
                status == EngineStatus.Restarting -> InlineMessage(
                    text = UiText.ENGINE_RECONNECTING,
                    tone = Tone.Warning,
                )
            }

            if (suggestLowEnd) {
                InlineMessage(
                    text = UiText.LOW_END_HINT,
                    tone = Tone.Warning,
                    actionLabel = UiText.LOW_END_ENABLE,
                    onAction = onEnableLowEnd,
                    secondaryLabel = UiText.LATER,
                    onSecondary = onDismissLowEnd,
                )
            }

            if (status != EngineStatus.Stopped) EngineStats(info)

            ProbeSection(probe = probe, running = running, recording = recording, onProbe = onProbe)
        }
    }
}

@Composable
private fun EngineStats(info: StateFlow<EngineInfo>) {
    val data by info.collectAsStateWithLifecycle()
    val xruns = data.outXRuns + data.inXRuns
    val rtt = data.roundTripMs
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(UiText.STAT_RTT, if (rtt > 0f) UiText.ms1(rtt) else "—", Modifier.weight(1f))
            StatTile(UiText.STAT_BUFFER, if (data.outBuffer > 0) UiText.ms1(data.outBufferMs) else "—", Modifier.weight(1f))
            StatTile(UiText.STAT_API, EngineInfo.apiLabel(data.outApi), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                UiText.STAT_XRUN,
                xruns.toString(),
                Modifier.weight(1f),
                if (xruns >= StudioUiState.LOW_END_HINT_XRUNS) Studio.Warning else Studio.TextPrimary,
            )
            StatTile(
                UiText.STAT_CPU,
                UiText.percent(data.cpuLoad),
                Modifier.weight(1f),
                when {
                    data.cpuLoad > 0.9f -> Studio.Danger
                    data.cpuLoad > 0.7f -> Studio.Warning
                    else -> Studio.TextPrimary
                },
            )
            Spacer(Modifier.weight(1f))
        }
    }
}

private fun probeFailureText(reason: ProbeFailure): String = when (reason) {
    ProbeFailure.NotRunning -> UiText.PROBE_FAIL_NOT_RUNNING
    ProbeFailure.NoSignal -> UiText.PROBE_FAIL_NO_SIGNAL
    ProbeFailure.Inconsistent -> UiText.PROBE_FAIL_INCONSISTENT
    ProbeFailure.TooShort -> UiText.PROBE_FAIL_TOO_SHORT
    ProbeFailure.Timeout -> UiText.PROBE_FAIL_TIMEOUT
}

@Composable
private fun ProbeSection(
    probe: ProbeUi,
    running: Boolean,
    recording: Boolean,
    onProbe: () -> Unit,
) {
    val measuring = probe is ProbeUi.Running
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GhostButton(
            text = if (measuring) UiText.PROBE_RUNNING else UiText.PROBE_BUTTON,
            onClick = onProbe,
            modifier = Modifier.fillMaxWidth(),
            enabled = running && !recording && !measuring,
        )
        when {
            probe is ProbeUi.Done -> Text(UiText.probeOk(probe.lagMs), style = Studio.Body.copy(color = Studio.Accent))
            probe is ProbeUi.Failed -> Text(probeFailureText(probe.reason), style = Studio.BodyDim.copy(color = Studio.Warning))
            !running -> Text(UiText.PROBE_NEEDS_ENGINE, style = Studio.BodyDim)
            else -> Text(UiText.PROBE_HINT, style = Studio.BodyDim)
        }
    }
}

// ---- meters ----

@Composable
fun MetersPanel(meters: StateFlow<Meters>, modifier: Modifier = Modifier) {
    StudioPanel(UiText.PANEL_METERS, modifier, accent = Studio.MeterGreen) {
        MeterBars(meters)
    }
}

@Composable
private fun MeterBars(meters: StateFlow<Meters>) {
    val m by meters.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LevelMeter(m.inPeak, UiText.METER_IN)
        LevelMeter(m.outPeakL, UiText.METER_OUT_L)
        LevelMeter(m.outPeakR, UiText.METER_OUT_R)
        ReductionMeter(m.compressorGrDb, UiText.METER_GR)
    }
}

// ---- dsp ----

@Composable
private fun KnobRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Top,
        content = content,
    )
}

@Composable
fun GatePanel(
    gate: GateParams,
    onChange: ((GateParams) -> GateParams) -> Unit,
    meters: StateFlow<Meters>,
    modifier: Modifier = Modifier,
) {
    StudioPanel(
        title = UiText.PANEL_GATE,
        modifier = modifier,
        accent = Studio.Violet,
        trailing = {
            if (gate.enabled) GateLed(meters)
            Spacer(Modifier.width(8.dp))
            PanelSwitch(gate.enabled, { on -> onChange { it.copy(enabled = on) } }, UiText.PANEL_GATE)
        },
    ) {
        Box(Modifier.alpha(if (gate.enabled) 1f else 0.45f)) {
            KnobRow {
                Knob(
                    value = gate.thresholdDb,
                    onValueChange = { v -> onChange { it.copy(thresholdDb = v) } },
                    valueRange = -80f..-20f,
                    label = UiText.KNOB_THRESHOLD,
                    valueText = UiText.db(gate.thresholdDb),
                    defaultValue = GateParams().thresholdDb,
                    accent = Studio.Violet,
                )
                Knob(
                    value = gate.rangeDb,
                    onValueChange = { v -> onChange { it.copy(rangeDb = v) } },
                    valueRange = -80f..-6f,
                    label = UiText.KNOB_RANGE,
                    valueText = UiText.db(gate.rangeDb),
                    defaultValue = GateParams().rangeDb,
                    accent = Studio.Violet,
                )
                Knob(
                    value = gate.holdMs,
                    onValueChange = { v -> onChange { it.copy(holdMs = v) } },
                    valueRange = 0f..400f,
                    label = UiText.KNOB_HOLD,
                    valueText = UiText.ms(gate.holdMs),
                    defaultValue = GateParams().holdMs,
                    accent = Studio.Violet,
                )
                Knob(
                    value = gate.releaseMs,
                    onValueChange = { v -> onChange { it.copy(releaseMs = v) } },
                    valueRange = 20f..500f,
                    label = UiText.KNOB_RELEASE,
                    valueText = UiText.ms(gate.releaseMs),
                    defaultValue = GateParams().releaseMs,
                    accent = Studio.Violet,
                )
            }
        }
    }
}

@Composable
private fun GateLed(meters: StateFlow<Meters>) {
    val flow = remember(meters) { meters.map { it.gateOpen > 0.5f }.distinctUntilChanged() }
    val open by flow.collectAsStateWithLifecycle(initialValue = true)
    val color = if (open) Studio.Accent else Studio.TextDisabled
    Text(if (open) UiText.GATE_OPEN else UiText.GATE_CLOSED, style = Studio.Label.copy(color = color, fontSize = 11.sp))
}

@Composable
fun CompressorPanel(
    compressor: CompressorParams,
    onChange: ((CompressorParams) -> CompressorParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaults = CompressorParams()
    StudioPanel(
        title = UiText.PANEL_COMPRESSOR,
        modifier = modifier,
        accent = Studio.Violet,
        trailing = {
            PanelSwitch(compressor.enabled, { on -> onChange { it.copy(enabled = on) } }, UiText.PANEL_COMPRESSOR)
        },
    ) {
        Column(
            Modifier.alpha(if (compressor.enabled) 1f else 0.45f),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            KnobRow {
                Knob(
                    value = compressor.thresholdDb,
                    onValueChange = { v -> onChange { it.copy(thresholdDb = v) } },
                    valueRange = -60f..0f,
                    label = UiText.KNOB_THRESHOLD,
                    valueText = UiText.db(compressor.thresholdDb),
                    defaultValue = defaults.thresholdDb,
                    accent = Studio.Violet,
                )
                Knob(
                    value = compressor.ratio,
                    onValueChange = { v -> onChange { it.copy(ratio = v) } },
                    valueRange = 1f..10f,
                    label = UiText.KNOB_RATIO,
                    valueText = UiText.ratio(compressor.ratio),
                    defaultValue = defaults.ratio,
                    accent = Studio.Violet,
                )
                Knob(
                    value = compressor.attackMs,
                    onValueChange = { v -> onChange { it.copy(attackMs = v) } },
                    valueRange = 1f..60f,
                    label = UiText.KNOB_ATTACK,
                    valueText = UiText.ms(compressor.attackMs),
                    defaultValue = defaults.attackMs,
                    accent = Studio.Violet,
                )
            }
            KnobRow {
                Knob(
                    value = compressor.releaseMs,
                    onValueChange = { v -> onChange { it.copy(releaseMs = v) } },
                    valueRange = 20f..500f,
                    label = UiText.KNOB_RELEASE,
                    valueText = UiText.ms(compressor.releaseMs),
                    defaultValue = defaults.releaseMs,
                    accent = Studio.Violet,
                )
                Knob(
                    value = compressor.makeupDb,
                    onValueChange = { v -> onChange { it.copy(makeupDb = v) } },
                    valueRange = 0f..18f,
                    label = UiText.KNOB_MAKEUP,
                    valueText = UiText.dbSigned(compressor.makeupDb),
                    defaultValue = defaults.makeupDb,
                    accent = Studio.Violet,
                )
                Knob(
                    value = compressor.mix,
                    onValueChange = { v -> onChange { it.copy(mix = v) } },
                    valueRange = 0f..1f,
                    label = UiText.KNOB_MIX,
                    valueText = UiText.percent(compressor.mix),
                    defaultValue = defaults.mix,
                    accent = Studio.Violet,
                )
            }
        }
    }
}

// ---- mixer ----

@Composable
fun MixerPanel(
    mixer: MixerState,
    onChange: ((MixerState) -> MixerState) -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioPanel(UiText.PANEL_MIXER, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SwitchRow(
                title = UiText.MIX_AGC_TITLE,
                subtitle = UiText.MIX_AGC_SUBTITLE,
                checked = mixer.agcOn,
                onCheckedChange = { on -> onChange { it.copy(agcOn = on) } },
            )
            if (mixer.agcOn) {
                StudioSlider(
                    label = UiText.MIX_AGC_MAX,
                    valueText = UiText.dbSigned(mixer.agcMaxGainDb),
                    value = mixer.agcMaxGainDb,
                    onValueChange = { v -> onChange { it.copy(agcMaxGainDb = v) } },
                    range = 6f..36f,
                )
            }
            StudioSlider(
                label = UiText.MIX_MIC,
                valueText = UiText.dbSigned(mixer.inputGainDb),
                value = mixer.inputGainDb,
                onValueChange = { v -> onChange { it.copy(inputGainDb = v) } },
                range = -12f..24f,
            )
            StudioSlider(
                label = UiText.MIX_VOICE,
                valueText = UiText.percent(mixer.voiceGain),
                value = mixer.voiceGain,
                onValueChange = { v -> onChange { it.copy(voiceGain = v) } },
                range = 0f..1.5f,
            )
            StudioSlider(
                label = UiText.MIX_SFX,
                valueText = UiText.percent(mixer.sfxGain),
                value = mixer.sfxGain,
                onValueChange = { v -> onChange { it.copy(sfxGain = v) } },
                range = 0f..1.5f,
            )
            StudioSlider(
                label = UiText.MIX_MASTER,
                valueText = UiText.percent(mixer.masterGain),
                value = mixer.masterGain,
                onValueChange = { v -> onChange { it.copy(masterGain = v) } },
                range = 0f..1.5f,
            )
            SwitchRow(
                title = UiText.MONITOR_TITLE,
                subtitle = UiText.MONITOR_SUBTITLE,
                checked = mixer.monitorOn,
                onCheckedChange = { on -> onChange { it.copy(monitorOn = on) } },
            )
        }
    }
}

// ---- sfx ----

private const val PAD_COLUMNS = 4
private const val CUSTOM_FIRST_SLOT = 8

@Composable
private fun PadGrid(pads: List<SfxPad>, tint: Color, onTrigger: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (rowPads in pads.chunked(PAD_COLUMNS)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (pad in rowPads) {
                    SfxPadButton(
                        emoji = pad.emoji,
                        label = pad.name,
                        tint = tint,
                        onTrigger = { onTrigger(pad.slot) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(PAD_COLUMNS - rowPads.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun SfxPanel(
    custom: Map<Int, String>,
    message: String?,
    enabled: Boolean,
    onTrigger: (Int) -> Unit,
    onStop: () -> Unit,
    onPick: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tints = remember { listOf(Studio.Accent, Studio.Violet, Studio.Warning, Studio.Danger) }
    var editing by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Int?>(null) }

    StudioPanel(
        UiText.PANEL_SFX,
        modifier,
        accent = Studio.Warning,
        trailing = { GhostButton(UiText.SFX_STOP_ALL, onStop, color = Studio.Danger) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!enabled) InlineMessage(text = UiText.SFX_NEEDS_ENGINE, tone = Tone.Warning)

            for (category in SfxCategory.entries) {
                Text(category.title, style = Studio.Label, modifier = Modifier.padding(top = 4.dp))
                PadGrid(pads = SfxCatalog.inCategory(category), tint = category.tint, onTrigger = onTrigger)
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(UiText.SFX_CUSTOM, style = Studio.Label, modifier = Modifier.weight(1f))
                StudioChip(
                    label = if (editing) UiText.SFX_DONE else UiText.SFX_EDIT,
                    selected = editing,
                    onClick = { editing = !editing },
                )
            }
            for (row in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (col in 0 until PAD_COLUMNS) {
                        val slot = CUSTOM_FIRST_SLOT + row * PAD_COLUMNS + col
                        val name = custom[slot]
                        val tint = tints[col]
                        when {
                            name != null && !editing -> SfxPadButton(
                                emoji = "🎵",
                                label = name,
                                tint = tint,
                                onTrigger = { onTrigger(slot) },
                                modifier = Modifier.weight(1f),
                            )
                            name != null -> SfxSlotTile(
                                symbol = "✎",
                                label = name,
                                tint = tint,
                                filled = true,
                                onClick = { target = slot },
                                modifier = Modifier.weight(1f),
                            )
                            else -> SfxSlotTile(
                                symbol = "+",
                                label = UiText.SFX_ADD,
                                tint = tint,
                                onClick = { onPick(slot) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            if (custom.isEmpty() && message == null) Text(UiText.SFX_CUSTOM_HINT, style = Studio.BodyDim)
            if (message != null) {
                InlineMessage(
                    text = message,
                    tone = Tone.Danger,
                    actionLabel = UiText.DISMISS,
                    onAction = onDismissMessage,
                )
            }
        }
    }

    target?.let { slot ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(UiText.sfxPadTitle(custom[slot].orEmpty())) },
            confirmButton = {
                TextButton(onClick = {
                    target = null
                    onPick(slot)
                }) { Text(UiText.SFX_REPLACE) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        target = null
                        onRemove(slot)
                    }) { Text(UiText.SFX_REMOVE, color = Studio.Danger) }
                    TextButton(onClick = { target = null }) { Text(UiText.SFX_CANCEL) }
                }
            },
            containerColor = Studio.SurfaceHigh,
        )
    }
}

// ---- recording ----

@Composable
fun RecordPanel(
    format: RecordFormat,
    recording: Boolean,
    recordBusy: Boolean,
    exporting: Boolean,
    canRecord: Boolean,
    recordMessage: String?,
    lastRecording: RecordingResult?,
    info: StateFlow<EngineInfo>,
    onFormat: (RecordFormat) -> Unit,
    onToggle: () -> Unit,
    onShare: (File) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioPanel(UiText.PANEL_RECORD, modifier, accent = Studio.Danger) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecordButton(
                    recording = recording,
                    enabled = (canRecord || recording) && !recordBusy,
                    onClick = onToggle,
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    RecordTimer(info = info, recording = recording)
                    if (!canRecord && !recording) Text(UiText.REC_NEEDS_ENGINE, style = Studio.BodyDim)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(UiText.REC_FORMAT, style = Studio.Label)
                RecordFormat.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { item ->
                            StudioChip(
                                label = item.label,
                                selected = item == format,
                                onClick = { onFormat(item) },
                                modifier = Modifier.weight(1f),
                                enabled = !recording && !recordBusy,
                            )
                        }
                    }
                }
            }

            if (exporting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Studio.Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(UiText.REC_EXPORTING, style = Studio.BodyDim)
                }
            }

            if (recordMessage != null) {
                InlineMessage(
                    text = recordMessage,
                    tone = Tone.Danger,
                    title = UiText.REC_FAILED,
                    actionLabel = UiText.DISMISS,
                    onAction = onDismiss,
                )
            }

            when (lastRecording) {
                is RecordingResult.Saved -> SavedRecording(lastRecording, onShare, onDismiss)
                is RecordingResult.Failed -> InlineMessage(
                    text = lastRecording.message,
                    tone = Tone.Danger,
                    title = UiText.REC_FAILED,
                    actionLabel = UiText.DISMISS,
                    onAction = onDismiss,
                )
                null -> Unit
            }
        }
    }
}

@Composable
private fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val description = if (recording) UiText.REC_STOP else UiText.REC_START
    Box(
        Modifier
            .size(72.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .border(3.dp, Studio.Danger, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (recording) {
            Box(Modifier.size(26.dp).background(Studio.Danger, RoundedCornerShape(6.dp)))
        } else {
            Box(Modifier.size(52.dp).background(Studio.Danger, CircleShape))
        }
    }
}

@Composable
private fun RecordTimer(info: StateFlow<EngineInfo>, recording: Boolean) {
    val data by info.collectAsStateWithLifecycle()
    val seconds = if (recording) data.recordedSeconds else 0f
    Text(
        text = UiText.clock(seconds),
        style = Studio.BigValue.copy(color = if (recording) Studio.Danger else Studio.TextPrimary, fontSize = 30.sp),
    )
}

@Composable
private fun SavedRecording(
    result: RecordingResult.Saved,
    onShare: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Studio.Accent.copy(alpha = 0.08f))
            .border(1.dp, Studio.Accent.copy(alpha = 0.4f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(UiText.REC_SAVED, style = Studio.Body.copy(color = Studio.Accent))
        Text(UiText.recordedLine(result.file.name, result.seconds), style = Studio.Value)
        if (result.droppedFrames > 0) {
            Text(UiText.droppedFrames(result.droppedFrames), style = Studio.BodyDim.copy(color = Studio.Warning))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(UiText.SHARE, onClick = { onShare(result.file) })
            GhostButton(UiText.DISMISS, onClick = onDismiss, color = Studio.TextSecondary)
        }
    }
}
