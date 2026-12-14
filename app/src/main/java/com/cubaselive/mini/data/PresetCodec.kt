package com.cubaselive.mini.data

import com.cubaselive.mini.audio.CompressorParams
import com.cubaselive.mini.audio.EqBand
import com.cubaselive.mini.audio.EqParams
import com.cubaselive.mini.audio.GateParams
import com.cubaselive.mini.audio.HarmonyParams
import com.cubaselive.mini.audio.RackState
import com.cubaselive.mini.audio.ReverbParams
import com.cubaselive.mini.audio.ScaleKind
import com.cubaselive.mini.audio.TunerParams
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A preset file written by a newer app version than this one. */
class PresetTooNewException(val schema: Int) : Exception("Preset schema $schema is newer than ${PresetCodec.SCHEMA}")

/**
 * JSON form of [RackState], used for user presets and the remembered last session.
 * Decoding is forgiving: a missing field keeps the value of `base` and numbers are clamped to the
 * ranges the engine accepts, so a hand-edited file can never push the engine out of range.
 * `monitorOn` is deliberately not stored: loading a preset must not be able to cause feedback.
 */
object PresetCodec {
    const val SCHEMA = 1

    fun encode(name: String, rack: RackState): String {
        val root = JSONObject()
        root.put("schema", SCHEMA)
        root.put("app", "cubase-live-mini")
        root.put("name", name)
        root.put("rack", rackToJson(rack))
        return root.toString(2)
    }

    /** Returns the preset name and the rack, or a failure for malformed or too-new files. */
    fun decode(json: String, base: RackState): Result<Pair<String, RackState>> = try {
        val root = JSONObject(json)
        val schema = root.optInt("schema", 1)
        if (schema > SCHEMA) {
            Result.failure(PresetTooNewException(schema))
        } else {
            val name = root.optString("name", "").trim()
            val rack = jsonToRack(root.getJSONObject("rack"), base)
            Result.success(name to rack)
        }
    } catch (e: JSONException) {
        Result.failure(e)
    }

    fun encodeRack(rack: RackState): String = rackToJson(rack).toString()

    fun decodeRack(json: String, base: RackState): RackState? = try {
        jsonToRack(JSONObject(json), base)
    } catch (e: JSONException) {
        null
    }

    private fun rackToJson(r: RackState): JSONObject = JSONObject().apply {
        put("gate", JSONObject().apply {
            put("enabled", r.gate.enabled)
            put("thresholdDb", r.gate.thresholdDb.toDouble())
            put("rangeDb", r.gate.rangeDb.toDouble())
            put("attackMs", r.gate.attackMs.toDouble())
            put("holdMs", r.gate.holdMs.toDouble())
            put("releaseMs", r.gate.releaseMs.toDouble())
            put("hysteresisDb", r.gate.hysteresisDb.toDouble())
        })
        put("compressor", JSONObject().apply {
            put("enabled", r.compressor.enabled)
            put("thresholdDb", r.compressor.thresholdDb.toDouble())
            put("ratio", r.compressor.ratio.toDouble())
            put("attackMs", r.compressor.attackMs.toDouble())
            put("releaseMs", r.compressor.releaseMs.toDouble())
            put("kneeDb", r.compressor.kneeDb.toDouble())
            put("makeupDb", r.compressor.makeupDb.toDouble())
            put("mix", r.compressor.mix.toDouble())
        })
        put("eq", JSONObject().apply {
            put("enabled", r.eq.enabled)
            put("pro", r.eq.pro)
            put("bands", JSONArray().apply {
                r.eq.bands.forEach { b ->
                    put(JSONObject().apply {
                        put("freq", b.freqHz.toDouble())
                        put("gain", b.gainDb.toDouble())
                        put("q", b.q.toDouble())
                    })
                }
            })
        })
        put("tuner", JSONObject().apply {
            put("correct", r.tuner.correct)
            put("keyRoot", r.tuner.keyRoot)
            put("scale", r.tuner.scale.name)
            put("retuneMs", r.tuner.retuneMs.toDouble())
            put("amount", r.tuner.amount.toDouble())
        })
        put("followKey", r.followKey)
        put("keyShift", r.keyShift)
        put("harmony", JSONObject().apply {
            put("enabled", r.harmony.enabled)
            put("thirdLevel", r.harmony.thirdLevel.toDouble())
            put("fifthLevel", r.harmony.fifthLevel.toDouble())
        })
        put("reverb", JSONObject().apply {
            put("enabled", r.reverb.enabled)
            put("size", r.reverb.size.toDouble())
            put("damp", r.reverb.damp.toDouble())
            put("mix", r.reverb.mix.toDouble())
        })
        put("mixer", JSONObject().apply {
            put("inputGainDb", r.mixer.inputGainDb.toDouble())
            put("voiceGain", r.mixer.voiceGain.toDouble())
            put("sfxGain", r.mixer.sfxGain.toDouble())
            put("masterGain", r.mixer.masterGain.toDouble())
            put("agcOn", r.mixer.agcOn)
            put("agcMaxGainDb", r.mixer.agcMaxGainDb.toDouble())
        })
    }

    private fun JSONObject.f(key: String, fallback: Float, lo: Float, hi: Float): Float {
        val v = optDouble(key, fallback.toDouble()).toFloat()
        return if (v.isNaN()) fallback else v.coerceIn(lo, hi)
    }

    private fun jsonToRack(o: JSONObject, base: RackState): RackState {
        val gate = o.optJSONObject("gate")?.let { g ->
            val d = base.gate
            GateParams(
                enabled = g.optBoolean("enabled", d.enabled),
                thresholdDb = g.f("thresholdDb", d.thresholdDb, -90f, 0f),
                rangeDb = g.f("rangeDb", d.rangeDb, -90f, 0f),
                attackMs = g.f("attackMs", d.attackMs, 0.1f, 50f),
                holdMs = g.f("holdMs", d.holdMs, 0f, 500f),
                releaseMs = g.f("releaseMs", d.releaseMs, 5f, 1000f),
                hysteresisDb = g.f("hysteresisDb", d.hysteresisDb, 0f, 20f),
            )
        } ?: base.gate

        val comp = o.optJSONObject("compressor")?.let { c ->
            val d = base.compressor
            CompressorParams(
                enabled = c.optBoolean("enabled", d.enabled),
                thresholdDb = c.f("thresholdDb", d.thresholdDb, -60f, 0f),
                ratio = c.f("ratio", d.ratio, 1f, 20f),
                attackMs = c.f("attackMs", d.attackMs, 0.1f, 200f),
                releaseMs = c.f("releaseMs", d.releaseMs, 10f, 2000f),
                kneeDb = c.f("kneeDb", d.kneeDb, 0f, 24f),
                makeupDb = c.f("makeupDb", d.makeupDb, -12f, 24f),
                mix = c.f("mix", d.mix, 0f, 1f),
            )
        } ?: base.compressor

        val eq = o.optJSONObject("eq")?.let { e ->
            val d = base.eq
            val arr = e.optJSONArray("bands")
            val bands = List(EqParams.BAND_COUNT) { i ->
                val fallback = d.bands[i]
                val b = arr?.optJSONObject(i)
                if (b == null) fallback else EqBand(
                    freqHz = b.f("freq", fallback.freqHz, 20f, 20000f),
                    gainDb = b.f("gain", fallback.gainDb, -18f, 18f),
                    q = b.f("q", fallback.q, 0.3f, 8f),
                )
            }
            EqParams(enabled = e.optBoolean("enabled", d.enabled), pro = e.optBoolean("pro", d.pro), bands = bands)
        } ?: base.eq

        val tuner = o.optJSONObject("tuner")?.let { t ->
            val d = base.tuner
            TunerParams(
                correct = t.optBoolean("correct", d.correct),
                keyRoot = t.optInt("keyRoot", d.keyRoot).coerceIn(0, 11),
                scale = if (t.has("scale")) ScaleKind.fromName(t.optString("scale")) else d.scale,
                retuneMs = t.f("retuneMs", d.retuneMs, 0f, 400f),
                amount = t.f("amount", d.amount, 0f, 1f),
            )
        } ?: base.tuner

        val harmony = o.optJSONObject("harmony")?.let { h ->
            val d = base.harmony
            HarmonyParams(
                enabled = h.optBoolean("enabled", d.enabled),
                thirdLevel = h.f("thirdLevel", d.thirdLevel, 0f, 1.5f),
                fifthLevel = h.f("fifthLevel", d.fifthLevel, 0f, 1.5f),
            )
        } ?: base.harmony

        val reverb = o.optJSONObject("reverb")?.let { r ->
            val d = base.reverb
            ReverbParams(
                enabled = r.optBoolean("enabled", d.enabled),
                size = r.f("size", d.size, 0f, 1f),
                damp = r.f("damp", d.damp, 0f, 1f),
                mix = r.f("mix", d.mix, 0f, 1f),
            )
        } ?: base.reverb

        val mixer = o.optJSONObject("mixer")?.let { m ->
            val d = base.mixer
            d.copy(
                inputGainDb = m.f("inputGainDb", d.inputGainDb, -24f, 24f),
                voiceGain = m.f("voiceGain", d.voiceGain, 0f, 2f),
                sfxGain = m.f("sfxGain", d.sfxGain, 0f, 2f),
                masterGain = m.f("masterGain", d.masterGain, 0f, 2f),
                agcOn = m.optBoolean("agcOn", d.agcOn),
                agcMaxGainDb = m.f("agcMaxGainDb", d.agcMaxGainDb, 0f, 36f),
            )
        } ?: base.mixer

        return RackState(
            gate = gate,
            compressor = comp,
            eq = eq,
            tuner = tuner,
            followKey = o.optBoolean("followKey", base.followKey),
            keyShift = o.optInt("keyShift", base.keyShift).coerceIn(-6, 6),
            harmony = harmony,
            reverb = reverb,
            mixer = mixer,
        )
    }
}
