package com.cubaselive.mini.data

import com.cubaselive.mini.audio.CompressorParams
import com.cubaselive.mini.audio.EqParams
import com.cubaselive.mini.audio.GateParams
import com.cubaselive.mini.audio.HarmonyParams
import com.cubaselive.mini.audio.RackState
import com.cubaselive.mini.audio.ReverbParams
import com.cubaselive.mini.audio.ScaleKind
import com.cubaselive.mini.audio.TunerParams

/** Presets that ship with the app. Read-only; they never touch the mixer or the monitor switch. */
object FactoryPresets {
    data class Entry(val id: String, val name: String, val rack: RackState)

    const val STUDIO_ID = "factory:studio"

    private fun eq(bass: Float, mid: Float, treble: Float): EqParams {
        val base = EqParams(bands = EqParams.FLAT_BANDS)
        return base.withBand(EqParams.BASS) { it.copy(gainDb = bass) }
            .withBand(EqParams.MID) { it.copy(gainDb = mid) }
            .withBand(EqParams.TREBLE) { it.copy(gainDb = treble) }
    }

    val all: List<Entry> = listOf(
        Entry(
            id = STUDIO_ID,
            name = "Phòng thu chuẩn",
            rack = RackState(),
        ),
        Entry(
            id = "factory:natural",
            name = "Giọng live tự nhiên",
            rack = RackState(
                tuner = TunerParams(correct = false),
                eq = eq(1.5f, 0f, 2.5f),
                reverb = ReverbParams(enabled = true, size = 0.45f, damp = 0.45f, mix = 0.18f),
            ),
        ),
        Entry(
            id = "factory:karaoke",
            name = "Karaoke ấm",
            rack = RackState(
                compressor = CompressorParams(thresholdDb = -20f, ratio = 3.5f, makeupDb = 4f),
                eq = eq(3f, -1f, 2f),
                tuner = TunerParams(correct = true, scale = ScaleKind.Major, retuneMs = 120f, amount = 0.6f),
                reverb = ReverbParams(enabled = true, size = 0.6f, damp = 0.4f, mix = 0.3f),
            ),
        ),
        Entry(
            id = "factory:rap",
            name = "Rap / nói",
            rack = RackState(
                gate = GateParams(thresholdDb = -45f),
                compressor = CompressorParams(thresholdDb = -22f, ratio = 4.5f, attackMs = 5f, makeupDb = 5f),
                tuner = TunerParams(correct = false),
                eq = eq(2f, 0f, 3f),
                reverb = ReverbParams(enabled = false),
            ),
        ),
        Entry(
            id = "factory:autotune",
            name = "Auto-Tune mạnh",
            rack = RackState(
                eq = eq(1f, 0f, 2f),
                tuner = TunerParams(correct = true, scale = ScaleKind.Major, retuneMs = 0f, amount = 1f),
                reverb = ReverbParams(enabled = true, size = 0.4f, damp = 0.5f, mix = 0.2f),
            ),
        ),
        Entry(
            id = "factory:harmony",
            name = "Hòa âm 3 giọng",
            rack = RackState(
                eq = eq(1.5f, 0f, 2f),
                tuner = TunerParams(correct = true, scale = ScaleKind.Major, retuneMs = 60f, amount = 0.8f),
                harmony = HarmonyParams(enabled = true, thirdLevel = 0.6f, fifthLevel = 0.5f),
                reverb = ReverbParams(enabled = true, size = 0.55f, damp = 0.4f, mix = 0.3f),
            ),
        ),
    )

    fun find(id: String): Entry? = all.firstOrNull { it.id == id }
}
