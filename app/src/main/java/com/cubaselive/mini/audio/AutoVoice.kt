package com.cubaselive.mini.audio

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** How hard Auto-Tune pulls the voice onto the notes. */
enum class SingerStyle(val label: String, val hint: String, val retuneMs: Float, val amount: Float) {
    Natural("Tự nhiên", "Nhẹ nhàng, nghe vẫn như giọng thật", 90f, 0.7f),
    Singer("Ca sĩ", "Chuẩn nốt nhưng vẫn mượt, hợp hát karaoke", 35f, 0.9f),
    Pop("Pop mạnh", "Bám nốt rất chặt, kiểu giọng thu âm hiện đại", 8f, 1f),
}

enum class AutoVoiceFailure { EngineOff, NoSignal, NoVoice }

/** What the assistant decided after listening to the singer. */
data class AutoVoicePlan(
    val inputGainDb: Float,
    val gateThresholdDb: Float,
    val compressorThresholdDb: Float,
    val compressorRatio: Float,
    val bassDb: Float,
    val midDb: Float,
    val trebleDb: Float,
    val voiceLabel: String,
    val lowNote: Int,
    val highNote: Int,
    val micWasWeak: Boolean,
)

sealed interface AutoVoiceUi {
    data object Idle : AutoVoiceUi

    data class Listening(val progress: Float, val voicedSeconds: Float) : AutoVoiceUi

    data class Done(val plan: AutoVoicePlan, val style: SingerStyle, val keyName: String?) : AutoVoiceUi

    data class Failed(val reason: AutoVoiceFailure) : AutoVoiceUi
}

/**
 * Collects the mic peak and the sung pitch while the singer performs a few lines and turns that into
 * rack settings. Pure Kotlin: feed it [add] once per meter tick, then call [plan].
 */
class AutoVoiceAnalyzer {
    private val allDb = ArrayList<Float>()
    private val voicedDb = ArrayList<Float>()
    private val notes = ArrayList<Float>()

    val voicedTicks: Int get() = voicedDb.size
    val ticks: Int get() = allDb.size

    fun add(peak: Float, sungMidi: Float) {
        val db = 20f * log10(max(peak, 1e-6f))
        allDb += db
        if (sungMidi >= 0f && peak > 1e-4f) {
            voicedDb += db
            notes += sungMidi
        }
    }

    fun hasSignal(): Boolean = allDb.isNotEmpty() && allDb.max() > -80f

    fun hasVoice(): Boolean = voicedDb.size >= MIN_VOICED_TICKS

    /** Null until enough voiced material was heard. */
    fun plan(): AutoVoicePlan? {
        if (!hasVoice()) return null
        val noise = percentile(allDb, 0.10f)
        val loud = percentile(voicedDb, 0.90f)
        val middle = percentile(voicedDb, 0.50f)

        val wanted = TARGET_PEAK_DB - loud
        val gain = wanted.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        val weak = wanted > MAX_GAIN_DB

        val loudAfter = loud + gain
        val noiseAfter = noise + gain
        val gate = (noiseAfter + 9f).coerceIn(-65f, -35f).coerceAtMost(loudAfter - 20f).coerceAtLeast(-70f)

        val spread = loud - middle
        val ratio = if (spread > 12f) 4f else 3f
        val compThreshold = (loudAfter - 8f).coerceIn(-30f, -10f)

        val median = percentile(notes, 0.5f)
        val low = percentile(notes, 0.05f).roundToInt()
        val high = percentile(notes, 0.95f).roundToInt()
        val deep = median < DEEP_VOICE_MIDI
        val bright = median >= BRIGHT_VOICE_MIDI
        val label = when {
            deep -> "Giọng trầm"
            bright -> "Giọng cao"
            else -> "Giọng trung"
        }
        return AutoVoicePlan(
            inputGainDb = gain,
            gateThresholdDb = gate,
            compressorThresholdDb = compThreshold,
            compressorRatio = ratio,
            bassDb = if (bright) -2f else 0.5f,
            midDb = if (deep) 1.5f else 0.5f,
            trebleDb = if (bright) 1.5f else 2.5f,
            voiceLabel = label,
            lowNote = low,
            highNote = high,
            micWasWeak = weak,
        )
    }

    private fun percentile(values: List<Float>, p: Float): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val index = (p * (sorted.size - 1)).roundToInt().coerceIn(0, sorted.size - 1)
        return sorted[index]
    }

    companion object {
        /** About 0.8 s of voiced material at 30 meter ticks per second. */
        const val MIN_VOICED_TICKS = 24
        const val LISTEN_SECONDS = 8f
        private const val TARGET_PEAK_DB = -10f
        private const val MIN_GAIN_DB = -6f
        private const val MAX_GAIN_DB = 24f
        private const val DEEP_VOICE_MIDI = 55f
        private const val BRIGHT_VOICE_MIDI = 62f
    }
}
