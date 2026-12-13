package com.cubaselive.mini.audio

/**
 * JNI surface of libcubaselive.so (see app/src/main/cpp/jni/jni_bridge.cpp).
 * Only [AudioEngineController] and [com.cubaselive.mini.data.AppLog] should call this directly.
 */
object NativeBridge {
    init {
        System.loadLibrary("cubaselive")
    }

    // Logging (usable before an engine exists)
    external fun nInitLog(path: String)
    external fun nLog(level: Int, tag: String, message: String)
    external fun nFlushLog()

    // Lifecycle
    external fun nCreate(): Long
    external fun nDestroy(handle: Long)
    external fun nStart(
        handle: Long,
        inputId: Int,
        outputId: Int,
        sampleRate: Int,
        lowEnd: Boolean,
        commMic: Boolean,
        presetMode: Int,
    ): Int

    external fun nStop(handle: Long)
    external fun nLastError(handle: Long): String
    external fun nGetInfo(handle: Long, out: DoubleArray)
    external fun nGetMeters(handle: Long, out: FloatArray)
    external fun nGetAnalysis(handle: Long, out: FloatArray)

    // Parameters
    external fun nSetMixer(handle: Long, id: Int, value: Float)
    external fun nSetDspEnabled(handle: Long, slot: Int, enabled: Boolean)
    external fun nSetDspParam(handle: Long, slot: Int, param: Int, value: Float)
    external fun nSetFxParam(handle: Long, fx: Int, param: Int, value: Float)
    external fun nSetLowEnd(handle: Long, on: Boolean)

    // Round-trip latency probe
    external fun nStartProbe(handle: Long): Boolean
    external fun nProbeState(handle: Long): Int
    external fun nFinishProbe(handle: Long, out: FloatArray): Boolean

    // Sound effects
    external fun nSfxTrigger(handle: Long, slot: Int, gain: Float)
    external fun nSfxStopAll(handle: Long)
    external fun nSfxLoad(handle: Long, slot: Int, pcm: FloatArray, frames: Int, channels: Int, sourceRate: Int): Boolean

    // Backing track (interleaved stereo float) and recording
    external fun nPushBacking(handle: Long, pcm: FloatArray, frames: Int): Int
    external fun nSetRecordOffset(handle: Long, frames: Int)
    external fun nRecStart(handle: Long, path: String, bitsPerSample: Int): Int
    external fun nRecStop(handle: Long): Long
}
