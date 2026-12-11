package com.cubaselive.mini.ui.studio

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cubaselive.mini.CubaseLiveApp
import com.cubaselive.mini.audio.AudioDeviceItem
import com.cubaselive.mini.audio.CompressorParams
import com.cubaselive.mini.audio.DeviceScan
import com.cubaselive.mini.audio.EngineInfo
import com.cubaselive.mini.audio.EngineStatus
import com.cubaselive.mini.audio.GateParams
import com.cubaselive.mini.audio.Meters
import com.cubaselive.mini.audio.MixerState
import com.cubaselive.mini.audio.ProbeFailure
import com.cubaselive.mini.audio.ProbeOutcome
import com.cubaselive.mini.audio.RecordFormat
import com.cubaselive.mini.audio.RecordingResult
import com.cubaselive.mini.audio.RoutingAdvice
import com.cubaselive.mini.audio.StartResult
import com.cubaselive.mini.data.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class StudioPhase { Loading, FatalError, NeedPermission, NoInput, Ready }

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
    val mixer: MixerState = MixerState(),

    val lowEnd: Boolean = false,
    val lowEndHintDismissed: Boolean = false,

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
    val isEngineActive: Boolean get() = status != EngineStatus.Stopped && status != EngineStatus.Error

    val suggestLowEnd: Boolean
        get() = !lowEnd && !lowEndHintDismissed && isRunning && xruns >= LOW_END_HINT_XRUNS

    companion object {
        const val LOW_END_HINT_XRUNS = 3
    }
}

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

    private val _state = MutableStateFlow(
        StudioUiState(
            engineAvailable = engine.isAvailable,
            engineLoadError = engine.loadError,
            lowEnd = settings.lowEndMode,
            recordFormat = settings.recordFormat,
        ),
    )
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    /** High-rate streams stay out of [state] so only the small composables that show them redraw. */
    val info: StateFlow<EngineInfo> = engine.info
    val meters: StateFlow<Meters> = engine.meters

    private val rescanRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var engineJob: Job? = null
    private var recordJob: Job? = null
    private var manualInput = false
    private var manualOutput = false
    private var runningInputId = -1
    private var runningOutputId = -1

    init {
        val s = _state.value
        engine.pushAll(s.gate, s.compressor, s.mixer)
        refreshPermissions()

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
            val engineActive = s.isEngineActive
            val keptIn = if (manualInput || engineActive) scan.inputs.firstOrNull { it.id == s.selectedInput?.id } else null
            val keptOut = if (manualOutput || engineActive) outputs.firstOrNull { it.id == s.selectedOutput?.id } else null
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
        restartIfDeviceLost()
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

    private fun restartIfDeviceLost() {
        val s = _state.value
        if (!s.isRunning || engineJob?.isActive == true) return
        val lostInput = s.inputs.none { it.id == runningInputId }
        val lostOutput = runningOutputId != 0 && s.outputs.none { it.id == runningOutputId }
        if (lostInput || lostOutput) {
            AppLog.w("Studio", "Active device disappeared (in=$runningInputId out=$runningOutputId), restarting engine")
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
            val result = engine.start(
                inputId = input.id,
                outputId = output.id,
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
        }
    }

    // ---- DSP and mixer ----

    fun updateGate(transform: (GateParams) -> GateParams) {
        val next = _state.updateAndGet { it.copy(gate = transform(it.gate)) }
        engine.setGate(next.gate)
    }

    fun updateCompressor(transform: (CompressorParams) -> CompressorParams) {
        val next = _state.updateAndGet { it.copy(compressor = transform(it.compressor)) }
        engine.setCompressor(next.compressor)
    }

    fun updateMixer(transform: (MixerState) -> MixerState) {
        val next = _state.updateAndGet { it.copy(mixer = transform(it.mixer)) }
        engine.setMixer(next.mixer)
    }

    /** Main thread only: the native pad queue has a single producer. */
    fun triggerSfx(slot: Int) {
        engine.triggerSfx(slot)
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
}
