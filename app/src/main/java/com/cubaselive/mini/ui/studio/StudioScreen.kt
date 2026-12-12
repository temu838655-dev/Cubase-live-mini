package com.cubaselive.mini.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.PlaybackCaptureService
import com.cubaselive.mini.ui.components.Glyph
import com.cubaselive.mini.ui.components.StatePlaceholder
import com.cubaselive.mini.ui.components.StudioSkeleton
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import com.cubaselive.mini.ui.youtube.BackingPanel
import com.cubaselive.mini.ui.youtube.YoutubePipPlayer
import com.cubaselive.mini.ui.youtube.YoutubePlayerSection
import java.io.File

@Composable
fun StudioScreen(
    vm: StudioViewModel,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onEnterPip: (() -> Unit)?,
    onPickSfx: (Int) -> Unit,
    pipMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    // A live singer should not have the screen lock mid-song.
    val view = LocalView.current
    val keepAwake = state.isEngineActive
    DisposableEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    if (pipMode) {
        YoutubePipPlayer(vm.youtube, modifier)
        return
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Studio.Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        StudioHeader(status = state.status, onOpenSettings = onOpenSettings)
        when (state.phase) {
            StudioPhase.Loading -> StudioSkeleton()

            StudioPhase.FatalError -> StatePlaceholder(
                glyph = Glyph.Warning,
                title = UiText.FATAL_TITLE,
                message = listOfNotNull(UiText.FATAL_MESSAGE, state.engineLoadError).joinToString("\n\n"),
                actionLabel = UiText.EXPORT_LOG,
                onAction = onOpenSettings,
                tint = Studio.Danger,
            )

            StudioPhase.NeedPermission -> StatePlaceholder(
                glyph = if (state.micPermanentlyDenied) Glyph.Lock else Glyph.Mic,
                title = UiText.PERM_TITLE,
                message = if (state.micPermanentlyDenied) UiText.PERM_DENIED_MESSAGE else UiText.PERM_MESSAGE,
                actionLabel = if (state.micPermanentlyDenied) UiText.PERM_OPEN_SETTINGS else UiText.PERM_GRANT,
                onAction = if (state.micPermanentlyDenied) onOpenAppSettings else onRequestPermission,
            )

            StudioPhase.NoInput -> StatePlaceholder(
                glyph = Glyph.MicOff,
                title = UiText.NO_INPUT_TITLE,
                message = UiText.NO_INPUT_MESSAGE,
                actionLabel = UiText.RESCAN,
                onAction = { vm.rescan() },
            )

            StudioPhase.Ready -> StudioContent(
                vm = vm,
                state = state,
                onShareRecording = onShareRecording,
                onToggleCapture = onToggleCapture,
                onEnterPip = onEnterPip,
                onPickSfx = onPickSfx,
            )
        }
    }
}

@Composable
private fun StudioContent(
    vm: StudioViewModel,
    state: StudioUiState,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onEnterPip: (() -> Unit)?,
    onPickSfx: (Int) -> Unit,
) {
    val youtube by vm.youtube.ui.collectAsStateWithLifecycle()
    BackHandler(enabled = youtube.canGoBack && !state.miniPlayer) { vm.youtube.goBack() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val playerHeight = (maxHeight * 0.4f).coerceIn(150.dp, 360.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            YoutubePlayerSection(
                session = vm.youtube,
                mini = state.miniPlayer,
                playerHeight = playerHeight,
                onToggleMini = { vm.setMiniPlayer(!state.miniPlayer) },
                onPip = onEnterPip,
                modifier = Modifier.widthIn(max = 640.dp),
            )
            StudioPanelList(
                vm = vm,
                state = state,
                onShareRecording = onShareRecording,
                onToggleCapture = onToggleCapture,
                onPickSfx = onPickSfx,
                pipAvailable = onEnterPip != null,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StudioPanelList(
    vm: StudioViewModel,
    state: StudioUiState,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onPickSfx: (Int) -> Unit,
    pipAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val captureState by vm.capture.collectAsStateWithLifecycle()
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.advice.isNotEmpty()) {
                item(key = "advice") { AdviceBanners(state.advice) }
            }
            item(key = "engine") {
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
                    onToggle = {
                        when (state.status) {
                            EngineStatus.Running, EngineStatus.Restarting -> vm.stopEngine()
                            EngineStatus.Error -> vm.retryEngine()
                            else -> vm.startEngine()
                        }
                    },
                    onRetry = { vm.retryEngine() },
                    onProbe = { vm.runProbe() },
                    onEnableLowEnd = { vm.setLowEnd(true) },
                    onDismissLowEnd = { vm.dismissLowEndHint() },
                )
            }
            item(key = "backing") {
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
            item(key = "meters") { MetersPanel(vm.meters) }
            item(key = "presets") {
                PresetPanel(
                    presets = state.presets,
                    loaded = state.presetsLoaded,
                    activeId = state.activePresetId,
                    notice = state.presetNotice,
                    onApply = { vm.applyPreset(it) },
                    onSave = { vm.savePreset(it) },
                    onDelete = { vm.deletePreset(it) },
                    onDismissNotice = { vm.dismissPresetNotice() },
                )
            }
            item(key = "autotune") {
                AutoTunePanel(
                    tuner = state.tuner,
                    followKey = state.followKey,
                    keyShift = state.keyShift,
                    meters = vm.meters,
                    analysis = vm.analysis,
                    onTuner = { vm.updateTuner(it) },
                    onTranspose = { vm.transposeKey(it) },
                    onScale = { vm.setScale(it) },
                    onFollow = { vm.setFollowKey(it) },
                    onResetKey = { vm.resetKeyDetection() },
                )
            }
            item(key = "harmony") {
                HarmonyPanel(harmony = state.harmony, onChange = { vm.updateHarmony(it) })
            }
            item(key = "gate") {
                GatePanel(gate = state.gate, onChange = { vm.updateGate(it) }, meters = vm.meters)
            }
            item(key = "compressor") {
                CompressorPanel(compressor = state.compressor, onChange = { vm.updateCompressor(it) })
            }
            item(key = "eq") {
                EqPanel(
                    eq = state.eq,
                    selectedBand = state.eqBand,
                    onChange = { vm.updateEq(it) },
                    onSelectBand = { vm.selectEqBand(it) },
                )
            }
            item(key = "reverb") {
                ReverbPanel(reverb = state.reverb, onChange = { vm.updateReverb(it) })
            }
            item(key = "mixer") {
                MixerPanel(mixer = state.mixer, onChange = { vm.updateMixer(it) })
            }
            item(key = "sfx") {
                SfxPanel(
                    custom = state.customSfx,
                    message = state.sfxMessage,
                    onTrigger = { vm.triggerSfx(it) },
                    onPick = onPickSfx,
                    onRemove = { vm.removeSfx(it) },
                    onDismissMessage = { vm.dismissSfxMessage() },
                )
            }
            item(key = "record") {
                RecordPanel(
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
            }
        }
    }
}
