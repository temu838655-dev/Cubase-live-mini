package com.cubaselive.mini.audio

import java.io.File

enum class EngineStatus {
    Stopped, Starting, Running, Restarting, Error;

    companion object {
        fun fromNative(value: Int): EngineStatus = entries.getOrElse(value) { Error }
    }
}

/** Whether the microphone delivers audio: [Retrying] while another capture mode is being tried, [NoSignal] when all failed, [Quiet] when a voice is there but too weak. */
enum class MicHealth { Ok, Retrying, NoSignal, Quiet }

enum class DeviceKind { BuiltIn, Wired, Usb, Bluetooth, Other }

data class AudioDeviceItem(
    val id: Int,
    val name: String,
    val kind: DeviceKind,
    /** Bluetooth SCO / BLE headset: the mic only works through the voice-communication route. */
    val isCommunication: Boolean = false,
    val isBuiltInSpeaker: Boolean = false,
    val isBuiltInMic: Boolean = false,
) {
    companion object {
        val SystemDefault = AudioDeviceItem(id = 0, name = "Mặc định hệ thống", kind = DeviceKind.Other)
    }
}

/** Index map of the double array filled by the native `fillInfo`. Mirrors `info::Index` in AudioEngine.h. */
internal object InfoIdx {
    const val STATE = 0
    const val SAMPLE_RATE = 1
    const val OUT_BURST = 2
    const val OUT_BUFFER = 3
    const val OUT_CAPACITY = 4
    const val IN_BURST = 5
    const val IN_BUFFER = 6
    const val OUT_API = 7
    const val IN_API = 8
    const val OUT_EXCLUSIVE = 9
    const val IN_EXCLUSIVE = 10
    const val OUT_DEVICE = 11
    const val IN_DEVICE = 12
    const val OUT_XRUNS = 13
    const val IN_XRUNS = 14
    const val IN_UNDERRUNS = 15
    const val IN_DRAINED = 16
    const val BACKING_UNDERRUNS = 17
    const val RECORDER_DROPPED = 18
    const val EST_OUT_MS = 19
    const val EST_IN_MS = 20
    const val MEASURED_RTT_MS = 21
    const val CPU_LOAD = 22
    const val LAST_RESULT = 23
    const val CALLBACKS = 24
    const val RECORDING = 25
    const val RECORDED_FRAMES = 26
    const val LOW_END = 27
    const val IN_PRESET = 28
    const val PROBE_STATE = 29
    const val RESTARTS = 30
    const val IN_CHANNELS = 31
    const val COUNT = 32
}

/** Mixer parameter ids. Mirrors `EngineCore::MixerParam`. */
internal object MixerId {
    const val INPUT_GAIN_DB = 0
    const val VOICE_GAIN = 1
    const val BACKING_GAIN = 2
    const val SFX_GAIN = 3
    const val MASTER_GAIN = 4
    const val MONITOR_ON = 5
    const val RECORD_BACKING_GAIN = 6
    const val RECORD_VOICE_GAIN = 7
    const val AGC_ON = 8
    const val AGC_MAX_GAIN_DB = 9
}

/** Insert-rack slot ids. Mirrors `SlotId` in DspChain.h. */
internal object DspSlot {
    const val GATE = 0
    const val COMPRESSOR = 1
    const val EQ = 2
    const val TUNER = 3
}

/** Mirrors `NoiseGate::Param`. */
internal object GateParam {
    const val THRESHOLD = 0
    const val RANGE = 1
    const val ATTACK = 2
    const val HOLD = 3
    const val RELEASE = 4
    const val HYSTERESIS = 5
}

/** Mirrors `Compressor::Param`. */
internal object CompParam {
    const val THRESHOLD = 0
    const val RATIO = 1
    const val ATTACK = 2
    const val RELEASE = 3
    const val KNEE = 4
    const val MAKEUP = 5
    const val MIX = 6
}

/** Defaults equal the C++ defaults in NoiseGate.cpp / Compressor.cpp. */
/** The defaults of Gate, Compressor, EQ, Reverb and Auto-Tune together are the "Phòng thu chuẩn" studio preset. */
data class GateParams(
    val enabled: Boolean = true,
    val thresholdDb: Float = -50f,
    /** A soft expander: the closed gate lowers the noise by 35 dB instead of cutting the mic dead. */
    val rangeDb: Float = -35f,
    val attackMs: Float = 2f,
    val holdMs: Float = 120f,
    val releaseMs: Float = 220f,
    val hysteresisDb: Float = 4f,
)

data class CompressorParams(
    val enabled: Boolean = true,
    val thresholdDb: Float = -20f,
    val ratio: Float = 3.5f,
    val attackMs: Float = 12f,
    val releaseMs: Float = 140f,
    val kneeDb: Float = 8f,
    val makeupDb: Float = 4f,
    val mix: Float = 1f,
)

data class MixerState(
    val inputGainDb: Float = 0f,
    val voiceGain: Float = 1f,
    /** Monitor level of the captured backing. The player already plays it, so the default is silent. */
    val backingGain: Float = 0f,
    val sfxGain: Float = 0.8f,
    val masterGain: Float = 1f,
    val monitorOn: Boolean = true,
    /** Automatic mic level: keeps a quiet or distant voice at a healthy level. */
    val agcOn: Boolean = true,
    val agcMaxGainDb: Float = 30f,
)

data class Meters(
    val inPeak: Float = 0f,
    val outPeakL: Float = 0f,
    val outPeakR: Float = 0f,
    val compressorGrDb: Float = 0f,
    val gateOpen: Float = 1f,
    val limiterGrDb: Float = 0f,
    /** Sung pitch as a fractional MIDI note, negative while nothing pitched is sung. */
    val sungMidi: Float = -1f,
    /** Note the tuner is steering towards, negative while unvoiced. */
    val targetMidi: Float = -1f,
    /** Mic peak after the trim and the automatic level, i.e. what the effects rack hears. */
    val micPeak: Float = 0f,
    /** Gain the automatic level is applying right now. */
    val agcGainDb: Float = 0f,
)

data class EngineInfo(
    val status: EngineStatus = EngineStatus.Stopped,
    val sampleRate: Int = 0,
    val outBurst: Int = 0,
    val outBuffer: Int = 0,
    val outCapacity: Int = 0,
    val inBurst: Int = 0,
    val inBuffer: Int = 0,
    val outApi: Int = 0,
    val inApi: Int = 0,
    val outExclusive: Boolean = false,
    val inExclusive: Boolean = false,
    val outXRuns: Int = 0,
    val inXRuns: Int = 0,
    val inUnderruns: Long = 0,
    val backingUnderruns: Long = 0,
    val recorderDropped: Long = 0,
    val estOutLatencyMs: Float = 0f,
    val estInLatencyMs: Float = 0f,
    val measuredRttMs: Float = 0f,
    val cpuLoad: Float = 0f,
    val restarts: Int = 0,
    val recording: Boolean = false,
    val recordedFrames: Long = 0,
    val lowEnd: Boolean = false,
    val errorMessage: String? = null,
) {
    /** Round-trip latency reported by the stream timestamps (output + input), 0 when unknown. */
    val estimatedRttMs: Float get() = estOutLatencyMs + estInLatencyMs

    /** Best available round-trip figure: the measured loopback value, else the timestamp estimate. */
    val roundTripMs: Float get() = if (measuredRttMs > 0f) measuredRttMs else estimatedRttMs

    val outBufferMs: Float get() = if (sampleRate > 0) outBuffer * 1000f / sampleRate else 0f

    val recordedSeconds: Float get() = if (sampleRate > 0) recordedFrames.toFloat() / sampleRate else 0f

    val isRunning: Boolean get() = status == EngineStatus.Running

    companion object {
        fun apiLabel(api: Int): String = when (api) {
            2 -> "AAudio"
            1 -> "OpenSL ES"
            else -> "—"
        }

        internal fun from(v: DoubleArray, errorMessage: String?): EngineInfo = EngineInfo(
            status = EngineStatus.fromNative(v[InfoIdx.STATE].toInt()),
            sampleRate = v[InfoIdx.SAMPLE_RATE].toInt(),
            outBurst = v[InfoIdx.OUT_BURST].toInt(),
            outBuffer = v[InfoIdx.OUT_BUFFER].toInt(),
            outCapacity = v[InfoIdx.OUT_CAPACITY].toInt(),
            inBurst = v[InfoIdx.IN_BURST].toInt(),
            inBuffer = v[InfoIdx.IN_BUFFER].toInt(),
            outApi = v[InfoIdx.OUT_API].toInt(),
            inApi = v[InfoIdx.IN_API].toInt(),
            outExclusive = v[InfoIdx.OUT_EXCLUSIVE] > 0.5,
            inExclusive = v[InfoIdx.IN_EXCLUSIVE] > 0.5,
            outXRuns = v[InfoIdx.OUT_XRUNS].toInt(),
            inXRuns = v[InfoIdx.IN_XRUNS].toInt(),
            inUnderruns = v[InfoIdx.IN_UNDERRUNS].toLong(),
            backingUnderruns = v[InfoIdx.BACKING_UNDERRUNS].toLong(),
            recorderDropped = v[InfoIdx.RECORDER_DROPPED].toLong(),
            estOutLatencyMs = v[InfoIdx.EST_OUT_MS].toFloat(),
            estInLatencyMs = v[InfoIdx.EST_IN_MS].toFloat(),
            measuredRttMs = v[InfoIdx.MEASURED_RTT_MS].toFloat(),
            cpuLoad = v[InfoIdx.CPU_LOAD].toFloat(),
            restarts = v[InfoIdx.RESTARTS].toInt(),
            recording = v[InfoIdx.RECORDING] > 0.5,
            recordedFrames = v[InfoIdx.RECORDED_FRAMES].toLong(),
            lowEnd = v[InfoIdx.LOW_END] > 0.5,
            errorMessage = errorMessage,
        )
    }
}

enum class RecordFormat(val label: String, val bitsPerSample: Int, val extension: String) {
    Wav16("WAV 16-bit", 16, "wav"),
    Wav24("WAV 24-bit", 24, "wav"),
    WavFloat("WAV 32-bit float", 32, "wav"),
    Aac320("AAC 320 kbps", 16, "m4a"),
}

sealed interface StartResult {
    data object Ok : StartResult
    data class Failed(val code: Int, val message: String) : StartResult
}

sealed interface RecordingResult {
    data class Saved(val file: File, val seconds: Float, val droppedFrames: Long) : RecordingResult
    data class Failed(val message: String) : RecordingResult
}

enum class ProbeFailure { NotRunning, NoSignal, Inconsistent, TooShort, Timeout }

sealed interface ProbeOutcome {
    data class Success(val lagMs: Float, val lagFrames: Int, val confidence: Float) : ProbeOutcome
    data class Failure(val reason: ProbeFailure) : ProbeOutcome
}
