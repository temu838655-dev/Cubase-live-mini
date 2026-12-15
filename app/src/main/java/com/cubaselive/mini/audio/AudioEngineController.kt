package com.cubaselive.mini.audio

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.cubaselive.mini.data.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The single owner of the native engine. Everything the UI needs to know comes out as flows
 * ([info] at ~4 Hz, [meters] at 30 Hz, 10 Hz in Low-End Mode); everything it wants done goes in
 * through the methods below. Parameter setters are cheap atomics on the native side and safe to
 * call from the main thread; start / stop / recording are suspending because they do file or
 * device I/O.
 */
class AudioEngineController(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val handle: Long
    val loadError: String?

    init {
        var h = 0L
        var error: String? = null
        try {
            h = NativeBridge.nCreate()
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
            AppLog.e("Engine", "Cannot create native engine", t)
        }
        handle = h
        loadError = error
    }

    val isAvailable: Boolean get() = handle != 0L

    private val lifecycleMutex = Mutex()
    private val infoBuffer = DoubleArray(InfoIdx.COUNT)
    private val meterBuffer = FloatArray(METER_FLOATS)
    private val analysisBuffer = FloatArray(Analysis.FLOATS)

    private val _info = MutableStateFlow(EngineInfo())
    val info: StateFlow<EngineInfo> = _info.asStateFlow()

    private val _meters = MutableStateFlow(Meters())
    val meters: StateFlow<Meters> = _meters.asStateFlow()

    private val _analysis = MutableStateFlow(Analysis())

    /** Key detection of the singer and of the backing track, ~4 Hz. */
    val analysis: StateFlow<Analysis> = _analysis.asStateFlow()

    private val _recordOffsetMs = MutableStateFlow(0f)
    val recordOffsetMs: StateFlow<Float> = _recordOffsetMs.asStateFlow()

    private val _recordingResults = MutableSharedFlow<RecordingResult>(extraBufferCapacity = 4)
    val recordingResults: SharedFlow<RecordingResult> = _recordingResults.asSharedFlow()

    private val _micHealth = MutableStateFlow(MicHealth.Ok)

    /** Whether the microphone delivers any signal at all; flips to [MicHealth.NoSignal] after every input mode failed. */
    val micHealth: StateFlow<MicHealth> = _micHealth.asStateFlow()

    private var lastStart = StartArgs()
    private var presetMode = 0
    private var silentMs = 0L
    private var runningMs = 0L
    private var quietMs = 0L
    private var rotating = false

    @Volatile private var lowEnd = false
    @Volatile private var autoOffset = true
    private var pollJob: Job? = null

    @Volatile private var pendingWav: File? = null
    @Volatile private var pendingFormat: RecordFormat = RecordFormat.Wav16

    /** True between a successful [startRecording] and the matching [stopRecording]. */
    val isRecordingActive: Boolean get() = pendingWav != null

    /** Pulls the latest native counters right away instead of waiting for the next poll tick. */
    fun refreshInfo() {
        if (isAvailable) readInfo()
    }

    // ---- lifecycle ----

    suspend fun start(inputId: Int, outputId: Int, lowEnd: Boolean, communicationMic: Boolean): StartResult {
        if (!isAvailable) return StartResult.Failed(-1, loadError ?: "Thư viện âm thanh không khả dụng")
        return lifecycleMutex.withLock {
            withContext(Dispatchers.Default) {
                this@AudioEngineController.lowEnd = lowEnd
                lastStart = StartArgs(inputId, outputId, lowEnd, communicationMic)
                presetMode = 0
                resetMicWatch()
                val code = NativeBridge.nStart(handle, inputId, outputId, 48_000, lowEnd, communicationMic, presetMode)
                if (code == 0) {
                    startService()
                    startPolling()
                    StartResult.Ok
                } else {
                    val message = NativeBridge.nLastError(handle).ifBlank { "Không mở được luồng âm thanh (mã $code)" }
                    readInfo()
                    StartResult.Failed(code, message)
                }
            }
        }
    }

    private fun resetMicWatch() {
        silentMs = 0L
        quietMs = 0L
        runningMs = 0L
        rotating = false
        _micHealth.value = MicHealth.Ok
    }

    /** The mic stayed digitally silent: reopen the input with the next capture mode (voice recognition, unprocessed, generic). */
    private fun rotateInputMode() {
        if (rotating) return
        if (presetMode >= 2) {
            if (_micHealth.value != MicHealth.NoSignal) {
                AppLog.w("Engine", "Mic silent in every input mode")
                _micHealth.value = MicHealth.NoSignal
            }
            silentMs = Long.MIN_VALUE / 2
            return
        }
        rotating = true
        _micHealth.value = MicHealth.Retrying
        scope.launch(Dispatchers.Default) {
            lifecycleMutex.withLock {
                presetMode += 1
                AppLog.w("Engine", "Mic silent, retrying with input mode $presetMode")
                val a = lastStart
                NativeBridge.nStart(handle, a.inputId, a.outputId, 48_000, a.lowEnd, a.communicationMic, presetMode)
                silentMs = 0L
                runningMs = 0L
            }
            rotating = false
        }
    }

    private fun watchMic(info: EngineInfo, inPeak: Float, micPeak: Float, stepMs: Long) {
        if (!info.isRunning || rotating) return
        runningMs += stepMs
        if (runningMs < 1_500L) return
        if (inPeak > 1e-6f) {
            silentMs = 0L
            val health = _micHealth.value
            if (health == MicHealth.Retrying || health == MicHealth.NoSignal) _micHealth.value = MicHealth.Ok
            watchLevel(micPeak, stepMs)
        } else {
            silentMs += stepMs
            if (silentMs >= 4_000L) rotateInputMode()
        }
    }

    /** A voice that is present but weak even after the automatic level raises [QUIET_HINT_MS] of speech. */
    private fun watchLevel(micPeak: Float, stepMs: Long) {
        when {
            micPeak > QUIET_CEILING -> {
                quietMs = 0L
                if (_micHealth.value == MicHealth.Quiet) _micHealth.value = MicHealth.Ok
            }
            micPeak > QUIET_FLOOR -> {
                quietMs += stepMs
                if (quietMs >= QUIET_HINT_MS && _micHealth.value == MicHealth.Ok) _micHealth.value = MicHealth.Quiet
            }
            else -> Unit
        }
    }

    suspend fun stop() {
        if (!isAvailable) return
        if (pendingWav != null) stopRecording()
        lifecycleMutex.withLock {
            withContext(Dispatchers.Default) {
                pollJob?.cancelAndJoin()
                pollJob = null
                NativeBridge.nStop(handle)
                stopService()
                _info.value = EngineInfo(lowEnd = lowEnd)
                _meters.value = Meters()
                _analysis.value = Analysis()
            }
        }
    }

    /** For the notification's Stop button. */
    fun stopAsync() {
        scope.launch { stop() }
    }

    fun setLowEnd(on: Boolean) {
        lowEnd = on
        if (isAvailable) NativeBridge.nSetLowEnd(handle, on)
    }

    // ---- parameters ----

    fun pushAll(rack: RackState) {
        setGate(rack.gate)
        setCompressor(rack.compressor)
        setEq(rack.eq)
        setTuner(rack.tuner)
        setHarmony(rack.harmony)
        setReverb(rack.reverb)
        setMixer(rack.mixer)
    }

    fun setEq(p: EqParams) {
        if (!isAvailable) return
        NativeBridge.nSetDspEnabled(handle, DspSlot.EQ, p.enabled)
        for (i in 0 until EqParams.BAND_COUNT) {
            val band = p.bands[i]
            NativeBridge.nSetDspParam(handle, DspSlot.EQ, i * 3, band.freqHz)
            NativeBridge.nSetDspParam(handle, DspSlot.EQ, i * 3 + 1, p.effectiveGainDb(i))
            NativeBridge.nSetDspParam(handle, DspSlot.EQ, i * 3 + 2, band.q)
        }
    }

    fun setTuner(p: TunerParams) {
        if (!isAvailable) return
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.KEY_ROOT, p.keyRoot.toFloat())
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.SCALE, p.scale.nativeId.toFloat())
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.RETUNE_MS, p.retuneMs)
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.AMOUNT, p.amount)
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.CORRECT, if (p.correct) 1f else 0f)
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.TUNING_CENTS, p.tuningCents)
    }

    /** Forgets what the detector has heard so far, e.g. when a new song starts. */
    fun resetKeyDetection() {
        if (!isAvailable) return
        NativeBridge.nSetDspParam(handle, DspSlot.TUNER, TunerParam.RESET_KEY, 1f)
        NativeBridge.nSetFxParam(handle, FxId.BACKING_KEY, 0, 1f)
    }

    fun setHarmony(p: HarmonyParams) {
        if (!isAvailable) return
        NativeBridge.nSetFxParam(handle, FxId.HARMONY, HarmonyParam.ENABLED, if (p.enabled) 1f else 0f)
        NativeBridge.nSetFxParam(handle, FxId.HARMONY, HarmonyParam.THIRD, p.thirdLevel)
        NativeBridge.nSetFxParam(handle, FxId.HARMONY, HarmonyParam.FIFTH, p.fifthLevel)
    }

    fun setReverb(p: ReverbParams) {
        if (!isAvailable) return
        NativeBridge.nSetFxParam(handle, FxId.REVERB, ReverbParam.ENABLED, if (p.enabled) 1f else 0f)
        NativeBridge.nSetFxParam(handle, FxId.REVERB, ReverbParam.SIZE, p.size)
        NativeBridge.nSetFxParam(handle, FxId.REVERB, ReverbParam.DAMP, p.damp)
        NativeBridge.nSetFxParam(handle, FxId.REVERB, ReverbParam.MIX, p.mix)
    }

    fun setGate(p: GateParams) {
        if (!isAvailable) return
        NativeBridge.nSetDspEnabled(handle, DspSlot.GATE, p.enabled)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.THRESHOLD, p.thresholdDb)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.RANGE, p.rangeDb)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.ATTACK, p.attackMs)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.HOLD, p.holdMs)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.RELEASE, p.releaseMs)
        NativeBridge.nSetDspParam(handle, DspSlot.GATE, GateParam.HYSTERESIS, p.hysteresisDb)
    }

    fun setCompressor(p: CompressorParams) {
        if (!isAvailable) return
        NativeBridge.nSetDspEnabled(handle, DspSlot.COMPRESSOR, p.enabled)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.THRESHOLD, p.thresholdDb)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.RATIO, p.ratio)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.ATTACK, p.attackMs)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.RELEASE, p.releaseMs)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.KNEE, p.kneeDb)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.MAKEUP, p.makeupDb)
        NativeBridge.nSetDspParam(handle, DspSlot.COMPRESSOR, CompParam.MIX, p.mix)
    }

    fun setMixer(m: MixerState) {
        if (!isAvailable) return
        NativeBridge.nSetMixer(handle, MixerId.INPUT_GAIN_DB, m.inputGainDb)
        NativeBridge.nSetMixer(handle, MixerId.VOICE_GAIN, m.voiceGain)
        NativeBridge.nSetMixer(handle, MixerId.BACKING_GAIN, m.backingGain)
        NativeBridge.nSetMixer(handle, MixerId.SFX_GAIN, m.sfxGain)
        NativeBridge.nSetMixer(handle, MixerId.MASTER_GAIN, m.masterGain)
        NativeBridge.nSetMixer(handle, MixerId.MONITOR_ON, if (m.monitorOn) 1f else 0f)
        NativeBridge.nSetMixer(handle, MixerId.AGC_ON, if (m.agcOn) 1f else 0f)
        NativeBridge.nSetMixer(handle, MixerId.AGC_MAX_GAIN_DB, m.agcMaxGainDb)
    }

    /** Feeds captured backing audio (interleaved stereo float at the engine rate). Called from the capture thread. */
    fun pushBacking(pcm: FloatArray, frames: Int): Int =
        if (isAvailable && _info.value.isRunning) NativeBridge.nPushBacking(handle, pcm, frames) else 0

    /** Stores a decoded sound in a custom pad slot. Only works once the engine has started. */
    fun loadSfx(slot: Int, sfx: DecodedSfx): Boolean =
        isAvailable && NativeBridge.nSfxLoad(handle, slot, sfx.pcm, sfx.frames, sfx.channels, sfx.sampleRate)

    /** Whether the captured backing is mixed into the recording. */
    fun setRecordBacking(on: Boolean) {
        if (isAvailable) NativeBridge.nSetMixer(handle, MixerId.RECORD_BACKING_GAIN, if (on) 1f else 0f)
    }

    /** Sample rate the engine runs at, or 48 kHz before it has started. */
    val sampleRate: Int get() = _info.value.sampleRate.takeIf { it > 0 } ?: 48_000

    /** Must be called from the main thread: the native pad queue has a single producer. */
    fun triggerSfx(slot: Int) {
        if (isAvailable) NativeBridge.nSfxTrigger(handle, slot, 1f)
    }

    fun stopSfx() {
        if (isAvailable) NativeBridge.nSfxStopAll(handle)
    }

    // ---- latency ----

    /** Offset (ms) applied to the backing inside the recording so the vocal lines up with it. */
    fun setRecordOffsetMs(ms: Float, manual: Boolean = true) {
        if (manual) autoOffset = false
        val rate = _info.value.sampleRate.takeIf { it > 0 } ?: 48_000
        val frames = (ms.coerceAtLeast(0f) * rate / 1000f).roundToInt()
        if (isAvailable) NativeBridge.nSetRecordOffset(handle, frames)
        _recordOffsetMs.value = ms
    }

    /** Plays three chirps and listens for them to measure the true round-trip latency. */
    suspend fun runLatencyProbe(): ProbeOutcome = withContext(Dispatchers.Default) {
        if (!isAvailable || !NativeBridge.nStartProbe(handle)) return@withContext ProbeOutcome.Failure(ProbeFailure.NotRunning)

        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (NativeBridge.nProbeState(handle) != PROBE_DONE) {
            if (SystemClock.elapsedRealtime() > deadline) return@withContext ProbeOutcome.Failure(ProbeFailure.Timeout)
            delay(50)
        }

        val out = FloatArray(4)
        if (!NativeBridge.nFinishProbe(handle, out)) return@withContext ProbeOutcome.Failure(ProbeFailure.Timeout)
        when (out[0].toInt()) {
            0 -> {
                autoOffset = false
                setRecordOffsetMs(out[1], manual = false)
                ProbeOutcome.Success(lagMs = out[1], lagFrames = out[2].roundToInt(), confidence = out[3])
            }
            1 -> ProbeOutcome.Failure(ProbeFailure.NoSignal)
            2 -> ProbeOutcome.Failure(ProbeFailure.Inconsistent)
            else -> ProbeOutcome.Failure(ProbeFailure.TooShort)
        }
    }

    // ---- recording ----

    /** Returns null on success, otherwise a message for the user. */
    suspend fun startRecording(format: RecordFormat): String? = withContext(Dispatchers.Default) {
        if (!isAvailable) return@withContext "Engine chưa sẵn sàng"
        if (pendingWav != null) return@withContext "Đang ghi âm rồi"

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val target = if (format == RecordFormat.Aac320) {
            File(File(context.cacheDir, "exports").apply { mkdirs() }, "Live_$stamp.wav")
        } else {
            File(recordingsDir(), "Live_$stamp.wav")
        }
        val code = NativeBridge.nRecStart(handle, target.absolutePath, format.bitsPerSample)
        if (code == 0) {
            pendingWav = target
            pendingFormat = format
            null
        } else {
            AppLog.e("Recorder", "nRecStart failed with code $code for ${target.absolutePath}")
            when (code) {
                -2 -> "Không tạo được file ghi âm trong bộ nhớ máy"
                -1 -> "Đang ghi âm rồi"
                -3 -> "Hãy bật engine trước khi ghi âm"
                else -> "Không bắt đầu ghi âm được (mã $code)"
            }
        }
    }

    suspend fun stopRecording(): RecordingResult = withContext(Dispatchers.IO) {
        val wav = pendingWav ?: return@withContext RecordingResult.Failed("Không có bản thu đang chạy")
        val format = pendingFormat
        pendingWav = null

        val dropped = _info.value.recorderDropped
        val frames = NativeBridge.nRecStop(handle)
        val rate = _info.value.sampleRate.takeIf { it > 0 } ?: 48_000

        val result: RecordingResult = if (frames <= 0L) {
            wav.delete()
            RecordingResult.Failed("Bản thu trống")
        } else if (format == RecordFormat.Aac320) {
            val m4a = File(recordingsDir(), wav.nameWithoutExtension + ".m4a")
            val encoded = AacExporter.encodeWavToM4a(wav, m4a, 320_000)
            wav.delete()
            encoded.fold(
                onSuccess = { RecordingResult.Saved(it, frames.toFloat() / rate, dropped) },
                onFailure = {
                    AppLog.e("Recorder", "AAC export failed", it)
                    RecordingResult.Failed("Xuất AAC thất bại: ${it.message ?: it.javaClass.simpleName}")
                },
            )
        } else {
            RecordingResult.Saved(wav, frames.toFloat() / rate, dropped)
        }
        AppLog.i("Recorder", "Recording finished: $result")
        _recordingResults.tryEmit(result)
        result
    }

    private fun recordingsDir(): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "Music")
        dir.mkdirs()
        return dir
    }

    // ---- polling ----

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch(Dispatchers.Default) {
            var tick = 0
            while (isActive) {
                NativeBridge.nGetMeters(handle, meterBuffer)
                _meters.value = Meters(
                    inPeak = meterBuffer[0],
                    outPeakL = meterBuffer[1],
                    outPeakR = meterBuffer[2],
                    compressorGrDb = meterBuffer[3],
                    gateOpen = meterBuffer[4],
                    limiterGrDb = meterBuffer[5],
                    sungMidi = meterBuffer[6],
                    targetMidi = meterBuffer[7],
                    micPeak = meterBuffer[8],
                    agcGainDb = meterBuffer[9],
                )
                val stepMs = if (lowEnd) LOW_END_POLL_MS else POLL_MS
                watchMic(_info.value, meterBuffer[0], meterBuffer[8], stepMs)
                val infoEvery = if (lowEnd) 3 else 4
                if (tick % infoEvery == 0) {
                    val info = readInfo()
                    maybeAutoOffset(info)
                    NativeBridge.nGetAnalysis(handle, analysisBuffer)
                    _analysis.value = Analysis.from(analysisBuffer)
                }
                tick++
                delay(stepMs)
            }
        }
    }

    @Synchronized
    private fun readInfo(): EngineInfo {
        NativeBridge.nGetInfo(handle, infoBuffer)
        val status = EngineStatus.fromNative(infoBuffer[InfoIdx.STATE].toInt())
        val error = if (status == EngineStatus.Error) NativeBridge.nLastError(handle).ifBlank { null } else null
        val info = EngineInfo.from(infoBuffer, error)
        _info.value = info
        return info
    }

    /** Until the user or the probe sets it, follow the stream-timestamp estimate. */
    private fun maybeAutoOffset(info: EngineInfo) {
        if (!autoOffset || info.estimatedRttMs <= 0f) return
        if (abs(info.estimatedRttMs - _recordOffsetMs.value) > 1f) setRecordOffsetMs(info.estimatedRttMs, manual = false)
    }

    // ---- foreground service ----

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, AudioForegroundService::class.java))
        } catch (e: Exception) {
            AppLog.w("Engine", "Foreground service not started: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun stopService() {
        context.stopService(Intent(context, AudioForegroundService::class.java))
    }

    private data class StartArgs(
        val inputId: Int = 0,
        val outputId: Int = 0,
        val lowEnd: Boolean = false,
        val communicationMic: Boolean = false,
    )

    private companion object {
        const val PROBE_DONE = 2
        const val METER_FLOATS = 10
        const val POLL_MS = 66L
        const val LOW_END_POLL_MS = 100L
        const val QUIET_FLOOR = 0.002f
        const val QUIET_CEILING = 0.03f
        const val QUIET_HINT_MS = 5_000L
    }
}
