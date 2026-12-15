package com.cubaselive.mini.ui.studio

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cubaselive.mini.CubaseLiveApp
import com.cubaselive.mini.audio.Analysis
import com.cubaselive.mini.audio.AutoVoiceAnalyzer
import com.cubaselive.mini.audio.AutoVoiceFailure
import com.cubaselive.mini.audio.AutoVoicePlan
import com.cubaselive.mini.audio.AutoVoiceUi
import com.cubaselive.mini.audio.AudioDeviceItem
import com.cubaselive.mini.audio.CaptureState
import com.cubaselive.mini.audio.CompressorParams
import com.cubaselive.mini.audio.DeviceKind
import com.cubaselive.mini.audio.DeviceScan
import com.cubaselive.mini.audio.EngineInfo
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.EqParams
import com.cubaselive.mini.audio.GateParams
import com.cubaselive.mini.audio.HarmonyParams
import com.cubaselive.mini.audio.Meters
import com.cubaselive.mini.audio.MicHealth
import com.cubaselive.mini.audio.MixerState
import com.cubaselive.mini.audio.ProbeFailure
import com.cubaselive.mini.audio.ProbeOutcome
import com.cubaselive.mini.audio.RackState
import com.cubaselive.mini.audio.RecordFormat
import com.cubaselive.mini.audio.RecordingResult
import com.cubaselive.mini.audio.ReverbParams
import com.cubaselive.mini.audio.RoutingAdvice
import com.cubaselive.mini.audio.ScaleKind
import com.cubaselive.mini.audio.SingerStyle
import com.cubaselive.mini.audio.StartResult
import com.cubaselive.mini.audio.TunerParams
import com.cubaselive.mini.data.AppLog
import com.cubaselive.mini.data.FactoryPresets
import com.cubaselive.mini.data.PresetCodec
import com.cubaselive.mini.data.PresetInfo
import com.cubaselive.mini.data.PresetTooNewException
import com.cubaselive.mini.data.SfxLibrary
import com.cubaselive.mini.ui.theme.UiText
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

enum class StudioPhase { Loading, FatalError, NeedPermission, NoInput, Ready }

/** One-shot outcome of a preset action, shown inline under the preset list. */
sealed interface PresetNotice {
    data class Saved(val name: String) : PresetNotice
    data class Loaded(val name: String) : PresetNotice
    data class Deleted(val name: String) : PresetNotice
    data object SaveFailed : PresetNotice
    data object LoadFailed : PresetNotice
    data object TooNew : PresetNotice
}

sealed interface ProbeUi {
    data object Idle : ProbeUi
    data object Running : ProbeUi
    data class Done(val lagMs: Float) : ProbeUi
    data class Failed(val reason: ProbeFailure) : ProbeUi
}

data class StudioUiState(
    val engineAvailable: Boolean = true,
    val engineLoadError: String? = null,
    val permissionChecked: Boolean = false,
    val micGranted: Boolean = false,
    val micPermanentlyDenied: Boolean = false,
    val scanned: Boolean = false,

    val inputs: List<AudioDeviceItem> = emptyList(),
    val outputs: List<AudioDeviceItem> = emptyList(),
    val selectedInput: AudioDeviceItem? = null,
    val selectedOutput: AudioDeviceItem? = null,
    val advice: List<RoutingAdvice> = emptyList(),

    val status: EngineStatus = EngineStatus.Stopped,
    val engineError: String? = null,
    val xruns: Int = 0,
    val recording: Boolean = false,
    val busy: Boolean = false,
    val startError: String? = null,
    val probe: ProbeUi = ProbeUi.Idle,

    val gate: GateParams = GateParams(),
    val compressor: CompressorParams = CompressorParams(),
    val eq: EqParams = EqParams(),
    val eqBand: Int = EqParams.MID,
    val tuner: TunerParams = TunerParams(),
    val followKey: Boolean = true,
    val keyShift: Int = 0,
    /** True once the key of the music has been heard, so Auto-Tune has a reference. */
    val keyKnown: Boolean = false,
    val harmony: HarmonyParams = HarmonyParams(),
    val reverb: ReverbParams = ReverbParams(),
    val mixer: MixerState = MixerState(),

    val presets: List<PresetInfo> = emptyList(),
    val presetsLoaded: Boolean = false,
    val activePresetId: String? = null,
    val presetNotice: PresetNotice? = null,

    val lowEnd: Boolean = false,
    val lowEndHintDismissed: Boolean = false,

    val customSfx: Map<Int, String> = emptyMap(),
    val sfxMessage: String? = null,
    val miniPlayer: Boolean = false,
    val recordBacking: Boolean = true,
    val autoPip: Boolean = true,

    val recordFormat: RecordFormat = RecordFormat.Wav16,
    val recordBusy: Boolean = false,
    val exporting: Boolean = false,
    val recordMessage: String? = null,
    val lastRecording: RecordingResult? = null,
) {
    val phase: StudioPhase
        get() = when {
            !engineAvailable -> StudioPhase.FatalError
            !permissionChecked || !scanned -> StudioPhase.Loading
            !micGranted -> StudioPhase.NeedPermission
            inputs.isEmpty() -> StudioPhase.NoInput
            else -> StudioPhase.Ready
        }

    val isRunning: Boolean get() = status == EngineStatus.Running

    /** Following the music's key, but no music has been heard yet: Auto-Tune stays out of the way. */
    val keyWaiting: Boolean get() = followKey && !keyKnown
    val isEngineActive: Boolean get() = status != EngineStatus.Stopped && status != EngineStatus.Error

    val suggestLowEnd: Boolean
        get() = !lowEnd && !lowEndHintDismissed && isRunning && xruns >= LOW_END_HINT_XRUNS

    companion object {
        const val LOW_END_HINT_XRUNS = 3
    }
}

internal fun rackOf(s: StudioUiState): RackState = RackState(
    gate = s.gate,
    compressor = s.compressor,
    eq = s.eq,
    tuner = s.tuner,
    followKey = s.followKey,
    keyShift = s.keyShift,
    harmony = s.harmony,
    reverb = s.reverb,
    mixer = s.mixer,
)

internal fun StudioUiState.withRack(r: RackState): StudioUiState = copy(
    gate = r.gate,
    compressor = r.compressor,
    eq = r.eq,
    tuner = r.tuner,
    followKey = r.followKey,
    keyShift = r.keyShift,
    harmony = r.harmony,
    reverb = r.reverb,
    mixer = r.mixer,
)

private data class EngineSnapshot(
    val status: EngineStatus,
    val recording: Boolean,
    val xruns: Int,
    val error: String?,
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CubaseLiveApp
    private val engine = app.engine
    private val devices = app.devices
    private val settings = app.settings

    private val presetRepo = app.presets

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    /** High-rate streams stay out of [state] so only the small composables that show them redraw. */
    val info: StateFlow<EngineInfo> = engine.info
    val meters: StateFlow<Meters> = engine.meters
    val analysis: StateFlow<Analysis> = engine.analysis
    val recordOffsetMs: StateFlow<Float> = engine.recordOffsetMs

    /** The embedded YouTube player and the capture of its audio. */
    val youtube = app.youtube
    private val sfxLibrary = app.sfx
    val capture: StateFlow<CaptureState> = app.capture.state
    val captureLevel: StateFlow<Float> = app.capture.level

    val micHealth: StateFlow<MicHealth> = engine.micHealth

    private val _autoVoice = MutableStateFlow<AutoVoiceUi>(AutoVoiceUi.Idle)

    /** Progress and outcome of the "Auto" assistant that tunes the rack to the singer's voice. */
    val autoVoice: StateFlow<AutoVoiceUi> = _autoVoice.asStateFlow()
    private var autoJob: Job? = null

    private val rescanRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var engineJob: Job? = null
    private var recordJob: Job? = null
    private var manualInput = false
    private var manualOutput = false
    private var runningInputId = -1
    private var runningOutputId = -1

    private var saveJob: Job? = null
    private var keyCandidate: Pair<Int, Boolean>? = null
    private var keyCandidateHits = 0
    private var keyMissedReadings = 0

    init {
        pushRack()
        engine.setRecordBacking(_state.value.recordBacking)
        refreshPermissions()
        refreshPresets()
        viewModelScope.launch {
            engine.analysis.collect { onAnalysis(it) }
        }
        viewModelScope.launch {
            youtube.ui
                .map { it.videoId }
                .distinctUntilChanged()
                .collect { resetKeyDetection() }
        }
        viewModelScope.launch {
            sfxLibrary.names.collect { names -> _state.update { it.copy(customSfx = names) } }
        }
        viewModelScope.launch {
            engine.info
                .map { it.isRunning }
                .distinctUntilChanged()
                .filter { it }
                .collect { reloadCustomSfx() }
        }

        viewModelScope.launch {
            merge(app.devices.deviceChanges(), rescanRequests)
                .conflate()
                .collect {
                    val scan = withContext(Dispatchers.Default) { devices.scan() }
                    applyScan(scan)
                }
        }
        viewModelScope.launch {
            engine.info
                .map { EngineSnapshot(it.status, it.recording, it.outXRuns + it.inXRuns, it.errorMessage) }
                .distinctUntilChanged()
                .collect { snap ->
                    _state.update {
                        it.copy(
                            status = snap.status,
                            recording = snap.recording,
                            xruns = snap.xruns,
                            engineError = snap.error,
                        )
                    }
                }
        }
        viewModelScope.launch {
            engine.recordingResults.collect { result ->
                _state.update { it.copy(lastRecording = result, exporting = false) }
            }
        }
        viewModelScope.launch {
            settings.lowEnd.collect { low ->
                _state.update { it.copy(lowEnd = low, lowEndHintDismissed = if (low) false else it.lowEndHintDismissed) }
            }
        }
    }

    // ---- permissions and devices ----

    fun refreshPermissions() {
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        _state.update {
            it.copy(
                permissionChecked = true,
                micGranted = granted,
                micPermanentlyDenied = if (granted) false else it.micPermanentlyDenied,
            )
        }
    }

    fun onPermissionResult(micGranted: Boolean, micPermanentlyDenied: Boolean) {
        _state.update {
            it.copy(
                permissionChecked = true,
                micGranted = micGranted,
                micPermanentlyDenied = !micGranted && micPermanentlyDenied,
            )
        }
        rescan()
    }

    fun rescan() {
        rescanRequests.tryEmit(Unit)
    }

    private fun applyScan(scan: DeviceScan) {
        val outputs = scan.outputs.ifEmpty { listOf(AudioDeviceItem.SystemDefault) }
        val (recommendedIn, recommendedOut) = devices.recommend(DeviceScan(scan.inputs, outputs))
        _state.update { s ->
            val keptIn = if (manualInput) scan.inputs.firstOrNull { it.id == s.selectedInput?.id } else null
            val keptOut = if (manualOutput) outputs.firstOrNull { it.id == s.selectedOutput?.id } else null
            val input = keptIn ?: recommendedIn
            val output = keptOut ?: recommendedOut
            s.copy(
                inputs = scan.inputs,
                outputs = outputs,
                selectedInput = input,
                selectedOutput = output,
                advice = devices.advice(input, output),
                scanned = true,
            )
        }
        reconcileRoute()
    }

    fun selectInput(item: AudioDeviceItem) {
        manualInput = true
        _state.update { it.copy(selectedInput = item, advice = devices.advice(item, it.selectedOutput)) }
        restartIfRunning()
    }

    fun selectOutput(item: AudioDeviceItem) {
        manualOutput = true
        _state.update { it.copy(selectedOutput = item, advice = devices.advice(it.selectedInput, item)) }
        restartIfRunning()
    }

    private fun restartIfRunning() {
        if (_state.value.isRunning) launchStart(restart = true)
    }

    /** A headset was plugged in or pulled out while singing: move the running engine to the new route. */
    private fun reconcileRoute() {
        val s = _state.value
        if (!s.isRunning || engineJob?.isActive == true) return
        val inputChanged = s.selectedInput?.id != runningInputId
        val outputChanged = (s.selectedOutput?.id ?: 0) != runningOutputId
        if (inputChanged || outputChanged) {
            AppLog.i(
                "Studio",
                "Route changed (in $runningInputId -> ${s.selectedInput?.id}, out $runningOutputId -> ${s.selectedOutput?.id}), restarting engine",
            )
            launchStart(restart = true)
        }
    }

    // ---- engine lifecycle ----

    fun startEngine() = launchStart(restart = false)

    fun retryEngine() = launchStart(restart = _state.value.status != EngineStatus.Stopped)

    fun stopEngine() {
        if (engineJob?.isActive == true) return
        engineJob = viewModelScope.launch {
            _state.update { it.copy(busy = true, startError = null, probe = ProbeUi.Idle) }
            engine.stop()
            devices.clearInputRoute()
            _state.update { it.copy(busy = false) }
        }
    }

    private fun launchStart(restart: Boolean) {
        val s = _state.value
        val input = s.selectedInput ?: return
        val output = s.selectedOutput ?: AudioDeviceItem.SystemDefault
        if (!s.micGranted || engineJob?.isActive == true) return

        engineJob = viewModelScope.launch {
            _state.update { it.copy(busy = true, startError = null, probe = ProbeUi.Idle) }
            if (restart) engine.stop()
            devices.applyInputRoute(input)
            val bluetoothAround = s.outputs.any { it.kind == DeviceKind.Bluetooth }
            val inputId = if (manualInput || input.isCommunication) input.id else 0
            val outputId = if (manualOutput || bluetoothAround) output.id else 0
            val result = engine.start(
                inputId = inputId,
                outputId = outputId,
                lowEnd = settings.lowEndMode,
                communicationMic = input.isCommunication,
            )
            when (result) {
                StartResult.Ok -> {
                    runningInputId = input.id
                    runningOutputId = output.id
                    AppLog.i("Studio", "Engine started: in=${input.name} out=${output.name}")
                }
                is StartResult.Failed -> {
                    devices.clearInputRoute()
                    AppLog.e("Studio", "Engine start failed (${result.code}): ${result.message}")
                    _state.update { it.copy(startError = result.message) }
                }
            }
            _state.update { it.copy(busy = false) }
            rescan()
        }
    }

    // ---- DSP and mixer ----

    fun updateGate(transform: (GateParams) -> GateParams) {
        val next = _state.updateAndGet { it.copy(gate = transform(it.gate), activePresetId = null) }
        engine.setGate(next.gate)
        scheduleSave()
    }

    fun updateCompressor(transform: (CompressorParams) -> CompressorParams) {
        val next = _state.updateAndGet { it.copy(compressor = transform(it.compressor), activePresetId = null) }
        engine.setCompressor(next.compressor)
        scheduleSave()
    }

    fun updateEq(transform: (EqParams) -> EqParams) {
        val next = _state.updateAndGet { it.copy(eq = transform(it.eq), activePresetId = null) }
        engine.setEq(next.eq)
        scheduleSave()
    }

    fun selectEqBand(index: Int) {
        _state.update { it.copy(eqBand = index.coerceIn(0, EqParams.BAND_COUNT - 1)) }
    }

    fun updateHarmony(transform: (HarmonyParams) -> HarmonyParams) {
        val next = _state.updateAndGet { it.copy(harmony = transform(it.harmony), activePresetId = null) }
        engine.setHarmony(next.harmony)
        scheduleSave()
    }

    fun updateReverb(transform: (ReverbParams) -> ReverbParams) {
        val next = _state.updateAndGet { it.copy(reverb = transform(it.reverb), activePresetId = null) }
        engine.setReverb(next.reverb)
        scheduleSave()
    }

    fun updateMixer(transform: (MixerState) -> MixerState) {
        val next = _state.updateAndGet { it.copy(mixer = transform(it.mixer)) }
        engine.setMixer(next.mixer)
        scheduleSave()
    }

    // ---- key and auto-tune ----

    /** What the engine is told: while the music's key is unknown, correction is held back instead of guessing. */
    private fun effectiveTuner(s: StudioUiState): TunerParams =
        if (s.keyWaiting) s.tuner.copy(correct = false) else s.tuner

    private fun pushTuner(s: StudioUiState) = engine.setTuner(effectiveTuner(s))

    private fun pushRack(s: StudioUiState = _state.value) {
        engine.pushAll(rackOf(s).copy(tuner = effectiveTuner(s)))
    }

    fun updateTuner(transform: (TunerParams) -> TunerParams) {
        val next = _state.updateAndGet { it.copy(tuner = transform(it.tuner), activePresetId = null) }
        pushTuner(next)
        scheduleSave()
    }

    /** Quick key change from the main screen: shifts the detected key, or the chosen key when not following. */
    fun transposeKey(semitones: Int) {
        val best = engine.analysis.value.best
        val next = _state.updateAndGet { s ->
            if (s.followKey) {
                val shift = Math.floorMod(s.keyShift + semitones + 6, 12) - 6
                val tuner = if (best != null) {
                    s.tuner.copy(keyRoot = Math.floorMod(best.root + shift, 12), scale = best.scale)
                } else {
                    s.tuner
                }
                s.copy(keyShift = shift, tuner = tuner, activePresetId = null)
            } else {
                s.copy(tuner = s.tuner.copy(keyRoot = Math.floorMod(s.tuner.keyRoot + semitones, 12)), activePresetId = null)
            }
        }
        pushTuner(next)
        scheduleSave()
    }

    /** Picking a key or a scale by hand takes over from the detector. */
    fun setKey(root: Int, scale: ScaleKind) {
        val next = _state.updateAndGet {
            it.copy(
                followKey = false,
                keyShift = 0,
                tuner = it.tuner.copy(keyRoot = Math.floorMod(root, 12), scale = scale, tuningCents = 0f),
                activePresetId = null,
            )
        }
        pushTuner(next)
        scheduleSave()
    }

    fun setScale(scale: ScaleKind) = setKey(_state.value.tuner.keyRoot, scale)

    fun setFollowKey(on: Boolean) {
        val next = _state.updateAndGet { s ->
            if (!on) {
                s.copy(followKey = false, tuner = s.tuner.copy(tuningCents = 0f), activePresetId = null)
            } else {
                val best = engine.analysis.value.best
                val tuner = if (best != null) {
                    s.tuner.copy(
                        keyRoot = Math.floorMod(best.root + s.keyShift, 12),
                        scale = best.scale,
                        tuningCents = best.tuningCents,
                    )
                } else {
                    s.tuner
                }
                s.copy(followKey = true, keyKnown = best != null, tuner = tuner, activePresetId = null)
            }
        }
        pushTuner(next)
        scheduleSave()
    }

    /** Forgets what the detector has heard, e.g. when a new song starts. Auto-Tune waits for the next key. */
    fun resetKeyDetection() {
        keyCandidate = null
        keyCandidateHits = 0
        keyMissedReadings = 0
        engine.resetKeyDetection()
        if (_state.value.keyKnown) {
            val next = _state.updateAndGet { it.copy(keyKnown = false) }
            pushTuner(next)
        }
    }

    /**
     * Auto-Tune follows only the key of the music. It has to hear the same key for about three
     * readings before it moves, and it lets go only when the music has clearly gone.
     */
    private fun onAnalysis(analysis: Analysis) {
        val music = analysis.best
        if (music == null) {
            keyCandidate = null
            keyCandidateHits = 0
            val heardSomething = analysis.backing.seconds > 0f
            if (_state.value.keyKnown && (!heardSomething || ++keyMissedReadings >= KEY_LOST_READINGS)) {
                keyMissedReadings = 0
                val next = _state.updateAndGet { it.copy(keyKnown = false) }
                pushTuner(next)
            }
            return
        }
        keyMissedReadings = 0
        val seen = music.root to music.minor
        if (seen == keyCandidate) keyCandidateHits++ else {
            keyCandidate = seen
            keyCandidateHits = 1
        }
        if (keyCandidateHits < KEY_STABLE_READINGS) return

        val s = _state.value
        val root = Math.floorMod(music.root + s.keyShift, 12)
        val tuningChanged = abs(s.tuner.tuningCents - music.tuningCents) >= TUNING_STEP_CENTS
        val sameKey = s.tuner.keyRoot == root && s.tuner.scale == music.scale
        if (s.keyKnown && sameKey && !tuningChanged) return
        AppLog.i("Key", "music key ${music.name} (= ${music.relativeName}), tuning ${music.tuningCents} cents, score ${music.score}")
        val next = _state.updateAndGet {
            val tuner = if (it.followKey) {
                it.tuner.copy(
                    keyRoot = root,
                    scale = music.scale,
                    tuningCents = if (tuningChanged || !it.keyKnown) music.tuningCents else it.tuner.tuningCents,
                )
            } else {
                it.tuner
            }
            it.copy(keyKnown = true, tuner = tuner)
        }
        pushTuner(next)
    }

    // ---- auto voice ----

    /** Listens for a few seconds and then sets gain, gate, compressor, EQ, key and Auto-Tune for this singer. */
    fun startAutoVoice(style: SingerStyle) {
        if (autoJob?.isActive == true) return
        if (!_state.value.isRunning) {
            _autoVoice.value = AutoVoiceUi.Failed(AutoVoiceFailure.EngineOff)
            return
        }
        autoJob = viewModelScope.launch {
            val analyzer = AutoVoiceAnalyzer()
            val totalMs = (AutoVoiceAnalyzer.LISTEN_SECONDS * 1000f).toLong()
            val startedAt = SystemClock.elapsedRealtime()
            _autoVoice.value = AutoVoiceUi.Listening(0f, 0f)
            withTimeoutOrNull(totalMs) {
                engine.meters.collect { m ->
                    analyzer.add(m.inPeak, m.sungMidi)
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    _autoVoice.value = AutoVoiceUi.Listening(
                        progress = (elapsed / totalMs.toFloat()).coerceIn(0f, 1f),
                        voicedSeconds = analyzer.voicedTicks / METER_TICKS_PER_SECOND,
                    )
                }
            }
            if (!_state.value.isRunning) {
                _autoVoice.value = AutoVoiceUi.Failed(AutoVoiceFailure.EngineOff)
                return@launch
            }
            if (!analyzer.hasSignal()) {
                _autoVoice.value = AutoVoiceUi.Failed(AutoVoiceFailure.NoSignal)
                return@launch
            }
            val plan = analyzer.plan()
            if (plan == null) {
                _autoVoice.value = AutoVoiceUi.Failed(AutoVoiceFailure.NoVoice)
                return@launch
            }
            applyAutoPlan(plan, style)
            _autoVoice.value = AutoVoiceUi.Done(plan, style, engine.analysis.value.best?.name)
        }
    }

    fun cancelAutoVoice() {
        autoJob?.cancel()
        _autoVoice.value = AutoVoiceUi.Idle
    }

    fun dismissAutoVoice() {
        if (autoJob?.isActive != true) _autoVoice.value = AutoVoiceUi.Idle
    }

    /** Changes only how strongly the voice is pulled onto the notes, e.g. after the assistant ran. */
    fun setSingerStyle(style: SingerStyle) {
        updateTuner { it.copy(correct = true, retuneMs = style.retuneMs, amount = style.amount) }
        val done = _autoVoice.value
        if (done is AutoVoiceUi.Done) _autoVoice.value = done.copy(style = style)
    }

    private fun applyAutoPlan(plan: AutoVoicePlan, style: SingerStyle) {
        updateMixer { it.copy(inputGainDb = 0f, agcOn = true) }
        updateGate { it.copy(enabled = true, thresholdDb = plan.gateThresholdDb) }
        updateCompressor {
            it.copy(
                enabled = true,
                thresholdDb = plan.compressorThresholdDb,
                ratio = plan.compressorRatio,
                makeupDb = 3f,
            )
        }
        updateEq { eq ->
            eq.copy(enabled = true)
                .withBand(EqParams.BASS) { it.copy(gainDb = plan.bassDb) }
                .withBand(EqParams.MID) { it.copy(gainDb = plan.midDb) }
                .withBand(EqParams.TREBLE) { it.copy(gainDb = plan.trebleDb) }
        }
        updateTuner { it.copy(correct = true, retuneMs = style.retuneMs, amount = style.amount) }
        setFollowKey(true)
        updateReverb { if (it.enabled) it else it.copy(enabled = true, size = 0.5f, damp = 0.45f, mix = 0.2f) }
    }

    // ---- presets ----

    fun refreshPresets() {
        viewModelScope.launch {
            val list = presetRepo.list()
            _state.update { it.copy(presets = list, presetsLoaded = true) }
        }
    }

    fun applyPreset(id: String) {
        viewModelScope.launch {
            val base = rackOf(_state.value)
            presetRepo.load(id, base).fold(
                onSuccess = { rack ->
                    val name = _state.value.presets.firstOrNull { it.id == id }?.name ?: ""
                    _state.update { it.withRack(rack).copy(activePresetId = id, presetNotice = PresetNotice.Loaded(name)) }
                    pushRack()
                    scheduleSave()
                },
                onFailure = { e ->
                    AppLog.w("Preset", "Load failed for $id: ${e.javaClass.simpleName}: ${e.message}")
                    _state.update {
                        it.copy(presetNotice = if (e is PresetTooNewException) PresetNotice.TooNew else PresetNotice.LoadFailed)
                    }
                },
            )
        }
    }

    fun savePreset(name: String) {
        viewModelScope.launch {
            presetRepo.save(name, rackOf(_state.value)).fold(
                onSuccess = { info ->
                    val list = presetRepo.list()
                    _state.update {
                        it.copy(presets = list, activePresetId = info.id, presetNotice = PresetNotice.Saved(info.name))
                    }
                },
                onFailure = { e ->
                    AppLog.w("Preset", "Save failed: ${e.javaClass.simpleName}: ${e.message}")
                    _state.update { it.copy(presetNotice = PresetNotice.SaveFailed) }
                },
            )
        }
    }

    fun deletePreset(id: String) {
        viewModelScope.launch {
            val name = _state.value.presets.firstOrNull { it.id == id }?.name ?: ""
            if (presetRepo.delete(id)) {
                val list = presetRepo.list()
                _state.update {
                    it.copy(
                        presets = list,
                        activePresetId = if (it.activePresetId == id) null else it.activePresetId,
                        presetNotice = PresetNotice.Deleted(name),
                    )
                }
            }
        }
    }

    fun dismissPresetNotice() {
        _state.update { it.copy(presetNotice = null) }
    }

    // ---- persistence of the last session ----

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            settings.lastRack = PresetCodec.encodeRack(rackOf(_state.value))
        }
    }

    private fun initialState(): StudioUiState {
        val base = StudioUiState(
            engineAvailable = engine.isAvailable,
            engineLoadError = engine.loadError,
            lowEnd = settings.lowEndMode,
            recordFormat = settings.recordFormat,
            miniPlayer = settings.miniPlayer,
            recordBacking = settings.recordBacking,
            autoPip = settings.autoPip,
        )
        // A rack saved before the studio defaults existed is replaced once, so everyone starts from the same sound.
        val current = settings.rackDefaultsVersion >= RACK_DEFAULTS_VERSION
        settings.rackDefaultsVersion = RACK_DEFAULTS_VERSION
        val saved = if (current) settings.lastRack?.let { PresetCodec.decodeRack(it, RackState()) } else null
        if (saved == null) return base.withRack(RackState()).copy(activePresetId = FactoryPresets.STUDIO_ID)
        return base.withRack(saved)
    }

    // ---- player and backing ----

    fun setMiniPlayer(on: Boolean) {
        settings.miniPlayer = on
        _state.update { it.copy(miniPlayer = on) }
    }

    fun setRecordBacking(on: Boolean) {
        settings.recordBacking = on
        engine.setRecordBacking(on)
        _state.update { it.copy(recordBacking = on) }
    }

    fun setAutoPip(on: Boolean) {
        settings.autoPip = on
        _state.update { it.copy(autoPip = on) }
    }

    /** Nudges how far the backing is delayed inside the recording so voice and music line up. */
    fun setRecordOffsetMs(ms: Float) {
        engine.setRecordOffsetMs(ms)
    }

    // ---- custom pads ----

    /** Custom sounds can only enter the engine once it runs, so they are loaded again at every start. */
    private suspend fun reloadCustomSfx() {
        for (slot in SfxLibrary.CUSTOM_SLOTS) {
            if (slot !in sfxLibrary.names.value) continue
            val decoded = sfxLibrary.load(slot) ?: continue
            withContext(Dispatchers.Default) { engine.loadSfx(slot, decoded) }
        }
    }

    fun importSfx(slot: Int, uri: Uri) {
        viewModelScope.launch {
            sfxLibrary.import(slot, uri).fold(
                onSuccess = { decoded ->
                    if (_state.value.isRunning) withContext(Dispatchers.Default) { engine.loadSfx(slot, decoded) }
                    _state.update { it.copy(sfxMessage = null) }
                },
                onFailure = { error ->
                    AppLog.e("Sfx", "Import failed", error)
                    _state.update { it.copy(sfxMessage = UiText.sfxImportFailed(error.message)) }
                },
            )
        }
    }

    fun removeSfx(slot: Int) {
        viewModelScope.launch { sfxLibrary.remove(slot) }
    }

    fun dismissSfxMessage() {
        _state.update { it.copy(sfxMessage = null) }
    }

    /** Main thread only: the native pad queue has a single producer. */
    fun triggerSfx(slot: Int) {
        engine.triggerSfx(slot)
    }

    fun stopSfx() {
        engine.stopSfx()
    }

    // ---- performance ----

    fun setLowEnd(on: Boolean) {
        settings.lowEndMode = on
    }

    fun dismissLowEndHint() {
        _state.update { it.copy(lowEndHintDismissed = true) }
    }

    // ---- latency probe ----

    fun runProbe() {
        val s = _state.value
        if (s.probe is ProbeUi.Running || !s.isRunning || s.recording) return
        _state.update { it.copy(probe = ProbeUi.Running) }
        viewModelScope.launch {
            val outcome = engine.runLatencyProbe()
            val ui = when (outcome) {
                is ProbeOutcome.Success -> ProbeUi.Done(outcome.lagMs)
                is ProbeOutcome.Failure -> ProbeUi.Failed(outcome.reason)
            }
            _state.update { it.copy(probe = ui) }
        }
    }

    // ---- recording ----

    fun setRecordFormat(format: RecordFormat) {
        val s = _state.value
        if (s.recording || s.recordBusy) return
        settings.recordFormat = format
        _state.update { it.copy(recordFormat = format) }
    }

    fun toggleRecording() {
        if (recordJob?.isActive == true) return
        recordJob = viewModelScope.launch {
            _state.update { it.copy(recordBusy = true, recordMessage = null) }
            if (engine.isRecordingActive) {
                if (_state.value.recordFormat == RecordFormat.Aac320) _state.update { it.copy(exporting = true) }
                engine.stopRecording()
                _state.update { it.copy(exporting = false) }
            } else {
                val error = engine.startRecording(_state.value.recordFormat)
                if (error != null) {
                    _state.update { it.copy(recordMessage = error) }
                } else {
                    _state.update { it.copy(lastRecording = null) }
                }
            }
            engine.refreshInfo()
            _state.update { it.copy(recordBusy = false) }
        }
    }

    fun dismissRecording() {
        _state.update { it.copy(lastRecording = null, recordMessage = null) }
    }

    private companion object {
        const val RACK_DEFAULTS_VERSION = 3
        const val KEY_STABLE_READINGS = 3
        const val KEY_LOST_READINGS = 4
        const val TUNING_STEP_CENTS = 8f
        const val METER_TICKS_PER_SECOND = 30f
        const val SAVE_DEBOUNCE_MS = 600L
    }
}
