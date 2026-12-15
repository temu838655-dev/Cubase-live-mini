package com.cubaselive.mini.ui.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.CapturePhase
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.PlaybackCaptureService
import com.cubaselive.mini.audio.RoutingAdvice
import com.cubaselive.mini.ui.components.FeatureGlyph
import com.cubaselive.mini.ui.components.FeatureIcon
import com.cubaselive.mini.ui.components.FeatureTile
import com.cubaselive.mini.ui.components.IconKnob
import com.cubaselive.mini.ui.theme.LocalLowEnd
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import com.cubaselive.mini.ui.youtube.BackingPanel
import java.io.File

private val Cyan = Color(0xFF5CE1FF)
private val Blue = Color(0xFF6FA8FF)
private val Pink = Color(0xFFFF7AC6)
private val Orange = Color(0xFFFF9F5C)
private val Lime = Color(0xFFB6F24D)
private val Steel = Color(0xFFB8C2D6)

/** One icon of the home grid. Tapping it opens that feature's own page. */
enum class Feature(
    val title: String,
    val icon: FeatureIcon,
    val accent: Color,
    val onText: String = UiText.FEATURE_ON,
    val offText: String = UiText.FEATURE_OFF,
) {
    Auto(UiText.FEATURE_AUTO, FeatureIcon.Auto, Studio.Accent),
    AutoTune(UiText.FEATURE_AUTOTUNE, FeatureIcon.Tune, Studio.Violet),
    Harmony(UiText.FEATURE_HARMONY, FeatureIcon.Harmony, Pink),
    Eq(UiText.FEATURE_EQ, FeatureIcon.Eq, Cyan),
    Reverb(UiText.FEATURE_REVERB, FeatureIcon.Reverb, Blue),
    Gate(UiText.FEATURE_GATE, FeatureIcon.Gate, Orange),
    Compressor(UiText.FEATURE_COMPRESSOR, FeatureIcon.Compressor, Studio.Warning),
    Mixer(UiText.FEATURE_MIXER, FeatureIcon.Mixer, Studio.Accent, UiText.FEATURE_MIXER_ON, UiText.FEATURE_MIXER_OFF),
    Sfx(UiText.FEATURE_SFX, FeatureIcon.Sfx, Pink, UiText.FEATURE_READY, UiText.FEATURE_NEEDS_MIC),
    Presets(UiText.FEATURE_PRESETS, FeatureIcon.Presets, Studio.Violet, UiText.FEATURE_PRESET_ON, UiText.FEATURE_PRESET_OFF),
    Record(UiText.FEATURE_RECORD, FeatureIcon.Record, Studio.Danger, UiText.FEATURE_REC_ON, UiText.FEATURE_READY),
    Backing(UiText.FEATURE_BACKING, FeatureIcon.Backing, Lime, UiText.FEATURE_BACKING_ON, UiText.FEATURE_BACKING_OFF),
    Device(UiText.FEATURE_DEVICE, FeatureIcon.Device, Steel, UiText.FEATURE_DEVICE_ON, UiText.FEATURE_DEVICE_OFF),
}

internal fun featureByName(name: String?): Feature? = Feature.entries.firstOrNull { it.name == name }

private fun isLit(feature: Feature, s: StudioUiState, captureOn: Boolean): Boolean = when (feature) {
    Feature.Auto, Feature.AutoTune -> s.tuner.correct
    Feature.Harmony -> s.harmony.enabled
    Feature.Eq -> s.eq.enabled
    Feature.Reverb -> s.reverb.enabled
    Feature.Gate -> s.gate.enabled
    Feature.Compressor -> s.compressor.enabled
    Feature.Mixer -> s.mixer.monitorOn
    Feature.Sfx -> s.isRunning
    Feature.Presets -> s.activePresetId != null
    Feature.Record -> s.recording
    Feature.Backing -> captureOn
    Feature.Device -> s.isRunning
}

/** The grid of feature icons, or the page of the feature that was tapped. */
@Composable
fun StudioHome(
    vm: StudioViewModel,
    state: StudioUiState,
    open: Feature?,
    onOpenChange: (Feature?) -> Unit,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onPickSfx: (Int) -> Unit,
    pipAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val lowEnd = LocalLowEnd.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedContent(
            targetState = open,
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize(),
            transitionSpec = {
                when {
                    lowEnd -> EnterTransition.None togetherWith ExitTransition.None
                    targetState != null ->
                        (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { it / 8 }) togetherWith fadeOut(tween(120))
                    else ->
                        fadeIn(tween(200)) togetherWith (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { it / 8 })
                }
            },
            label = "home-page",
        ) { page ->
            if (page == null) {
                FeatureGrid(vm = vm, state = state, onOpen = { onOpenChange(it) }, onToggleCapture = onToggleCapture)
            } else {
                FeaturePage(
                    feature = page,
                    vm = vm,
                    state = state,
                    onBack = { onOpenChange(null) },
                    onShareRecording = onShareRecording,
                    onToggleCapture = onToggleCapture,
                    onPickSfx = onPickSfx,
                    pipAvailable = pipAvailable,
                )
            }
        }
    }
}

@Composable
private fun FeatureGrid(
    vm: StudioViewModel,
    state: StudioUiState,
    onOpen: (Feature) -> Unit,
    onToggleCapture: () -> Unit,
) {
    val capture by vm.capture.collectAsStateWithLifecycle()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(96.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.advice.isNotEmpty() && state.isRunning) {
            item(key = "advice", span = { GridItemSpan(maxLineSpan) }) {
                AdviceRow(advice = state.advice.first(), onClick = { onOpen(Feature.Device) })
            }
        }
        if (state.keyWaiting && state.isRunning) {
            item(key = "listen", span = { GridItemSpan(maxLineSpan) }) {
                if (capture.phase == CapturePhase.Active) {
                    ListenRow(text = UiText.LISTEN_ACTIVE, onClick = null)
                } else {
                    ListenRow(text = UiText.LISTEN_START, onClick = onToggleCapture)
                }
            }
        }
        items(Feature.entries, key = { it.name }) { feature ->
            val lit = isLit(feature, state, capture.isOn)
            FeatureTile(
                title = feature.title,
                icon = feature.icon,
                accent = feature.accent,
                active = lit,
                stateText = if (lit) feature.onText else feature.offText,
                onClick = { onOpen(feature) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Auto-Tune needs the music's key: asks to listen to the player, or says that it is listening. */
@Composable
private fun ListenRow(text: String, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(16.dp)
    val click = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(Studio.Accent.copy(alpha = 0.12f), shape)
            .border(1.dp, Studio.Accent.copy(alpha = 0.4f), shape)
            .then(click)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(Studio.Accent, CircleShape),
        )
        Text(text, style = Studio.BodyDim.copy(color = Studio.TextPrimary), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun AdviceRow(advice: RoutingAdvice, onClick: () -> Unit) {
    val text = when (advice) {
        RoutingAdvice.SpeakerFeedback -> UiText.ADVICE_SPEAKER_SHORT
        RoutingAdvice.BluetoothLatency -> UiText.ADVICE_BLUETOOTH_SHORT
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(Studio.Warning.copy(alpha = 0.12f), shape)
            .border(1.dp, Studio.Warning.copy(alpha = 0.4f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(Studio.Warning, CircleShape),
        )
        Text(text, style = Studio.BodyDim.copy(color = Studio.TextPrimary), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FeaturePage(
    feature: Feature,
    vm: StudioViewModel,
    state: StudioUiState,
    onBack: () -> Unit,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onPickSfx: (Int) -> Unit,
    pipAvailable: Boolean,
) {
    Column(Modifier.fillMaxSize()) {
        FeatureHeader(feature = feature, onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FeatureBody(
                feature = feature,
                vm = vm,
                state = state,
                onShareRecording = onShareRecording,
                onToggleCapture = onToggleCapture,
                onPickSfx = onPickSfx,
                pipAvailable = pipAvailable,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun FeatureHeader(feature: Feature, onBack: () -> Unit) {
    val lowEnd = LocalLowEnd.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val backFill = if (lowEnd) {
            Modifier.background(Studio.SurfaceHigh, CircleShape)
        } else {
            Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2B303E), Color(0xFF181A22))), CircleShape)
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(backFill)
                .border(1.dp, Studio.Outline, CircleShape)
                .semantics { contentDescription = UiText.BACK }
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            FeatureGlyph(icon = FeatureIcon.Back, tint = Studio.TextPrimary, glyphSize = 22.dp)
        }
        IconKnob(icon = feature.icon, accent = feature.accent, knobSize = 36.dp)
        Text(feature.title, style = Studio.Title, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FeatureBody(
    feature: Feature,
    vm: StudioViewModel,
    state: StudioUiState,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onPickSfx: (Int) -> Unit,
    pipAvailable: Boolean,
) {
    when (feature) {
        Feature.Auto -> AutoVoicePanel(
            ui = vm.autoVoice,
            micHealth = vm.micHealth,
            engineRunning = state.isRunning,
            tuner = state.tuner,
            onStartEngine = { vm.startEngine() },
            onStart = { vm.startAutoVoice(it) },
            onCancel = { vm.cancelAutoVoice() },
            onStyle = { vm.setSingerStyle(it) },
            onToggleTune = { on -> vm.updateTuner { it.copy(correct = on) } },
        )

        Feature.AutoTune -> AutoTunePanel(
            tuner = state.tuner,
            followKey = state.followKey,
            keyWaiting = state.keyWaiting,
            keyShift = state.keyShift,
            meters = vm.meters,
            analysis = vm.analysis,
            onTuner = { vm.updateTuner(it) },
            onTranspose = { vm.transposeKey(it) },
            onScale = { vm.setScale(it) },
            onFollow = { vm.setFollowKey(it) },
            onResetKey = { vm.resetKeyDetection() },
        )

        Feature.Harmony -> HarmonyPanel(harmony = state.harmony, onChange = { vm.updateHarmony(it) })

        Feature.Eq -> EqPanel(
            eq = state.eq,
            selectedBand = state.eqBand,
            onChange = { vm.updateEq(it) },
            onSelectBand = { vm.selectEqBand(it) },
        )

        Feature.Reverb -> ReverbPanel(reverb = state.reverb, onChange = { vm.updateReverb(it) })

        Feature.Gate -> GatePanel(gate = state.gate, onChange = { vm.updateGate(it) }, meters = vm.meters)

        Feature.Compressor -> CompressorPanel(compressor = state.compressor, onChange = { vm.updateCompressor(it) })

        Feature.Mixer -> MixerPanel(mixer = state.mixer, onChange = { vm.updateMixer(it) })

        Feature.Sfx -> SfxPanel(
            custom = state.customSfx,
            message = state.sfxMessage,
            enabled = state.isRunning,
            onTrigger = { vm.triggerSfx(it) },
            onStop = { vm.stopSfx() },
            onPick = onPickSfx,
            onRemove = { vm.removeSfx(it) },
            onDismissMessage = { vm.dismissSfxMessage() },
        )

        Feature.Presets -> PresetPanel(
            presets = state.presets,
            loaded = state.presetsLoaded,
            activeId = state.activePresetId,
            notice = state.presetNotice,
            onApply = { vm.applyPreset(it) },
            onSave = { vm.savePreset(it) },
            onDelete = { vm.deletePreset(it) },
            onDismissNotice = { vm.dismissPresetNotice() },
        )

        Feature.Record -> RecordPanel(
            format = state.recordFormat,
            recording = state.recording,
            recordBusy = state.recordBusy,
            exporting = state.exporting,
            canRecord = state.isRunning,
            recordMessage = state.recordMessage,
            lastRecording = state.lastRecording,
            info = vm.info,
            onFormat = { vm.setRecordFormat(it) },
            onToggle = { vm.toggleRecording() },
            onShare = onShareRecording,
            onDismiss = { vm.dismissRecording() },
        )

        Feature.Backing -> {
            val captureState by vm.capture.collectAsStateWithLifecycle()
            BackingPanel(
                captureState = captureState,
                captureSupported = PlaybackCaptureService.isSupported,
                level = vm.captureLevel,
                recordOffset = vm.recordOffsetMs,
                engineRunning = state.isRunning,
                recordBacking = state.recordBacking,
                autoPip = state.autoPip,
                pipAvailable = pipAvailable,
                onToggleCapture = onToggleCapture,
                onRecordBacking = { vm.setRecordBacking(it) },
                onAutoPip = { vm.setAutoPip(it) },
                onOffset = { vm.setRecordOffsetMs(it) },
            )
        }

        Feature.Device -> {
            if (state.advice.isNotEmpty()) AdviceBanners(state.advice)
            EnginePanel(
                inputs = state.inputs,
                outputs = state.outputs,
                selectedInput = state.selectedInput,
                selectedOutput = state.selectedOutput,
                status = state.status,
                busy = state.busy,
                startError = state.startError,
                engineError = state.engineError,
                recording = state.recording,
                suggestLowEnd = state.suggestLowEnd,
                probe = state.probe,
                info = vm.info,
                onSelectInput = { vm.selectInput(it) },
                onSelectOutput = { vm.selectOutput(it) },
                onToggle = { togglePower(vm, state.status) },
                onRetry = { vm.retryEngine() },
                onProbe = { vm.runProbe() },
                onEnableLowEnd = { vm.setLowEnd(true) },
                onDismissLowEnd = { vm.dismissLowEndHint() },
            )
            MetersPanel(vm.meters)
        }
    }
}

internal fun togglePower(vm: StudioViewModel, status: EngineStatus) {
    when (status) {
        EngineStatus.Running, EngineStatus.Restarting -> vm.stopEngine()
        EngineStatus.Error -> vm.retryEngine()
        else -> vm.startEngine()
    }
}
