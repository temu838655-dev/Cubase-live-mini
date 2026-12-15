package com.cubaselive.mini.audio

/** Native ids for the effects added after the gate and compressor. Mirror the C++ enums. */
internal object FxId {
    const val REVERB = 0
    const val HARMONY = 1
    const val BACKING_KEY = 2
}

/** Mirrors `Tuner::Param`. */
internal object TunerParam {
    const val KEY_ROOT = 0
    const val SCALE = 1
    const val RETUNE_MS = 2
    const val AMOUNT = 3
    const val CORRECT = 4
    const val RESET_KEY = 6
    const val TUNING_CENTS = 7
}

/** Mirrors `Reverb::Param`. */
internal object ReverbParam {
    const val ENABLED = 0
    const val SIZE = 1
    const val DAMP = 2
    const val MIX = 3
}

/** Mirrors `Harmony::Param`. */
internal object HarmonyParam {
    const val ENABLED = 0
    const val THIRD = 1
    const val FIFTH = 2
}

/** Mirrors `ScaleType` in Scale.h. */
enum class ScaleKind(val nativeId: Int, val label: String) {
    Chromatic(0, "Mọi nốt"),
    Major(1, "Trưởng"),
    Minor(2, "Thứ");

    companion object {
        fun fromName(name: String?): ScaleKind = entries.firstOrNull { it.name == name } ?: Major
    }
}

/** One band of the 5-band equaliser: low shelf, three bells, high shelf. */
data class EqBand(val freqHz: Float, val gainDb: Float = 0f, val q: Float = 1f)

data class EqParams(
    val enabled: Boolean = true,
    /** false = Basic (bass / mid / treble sliders), true = Pro (all five bands). */
    val pro: Boolean = false,
    val bands: List<EqBand> = DEFAULT_BANDS,
) {
    fun withBand(index: Int, transform: (EqBand) -> EqBand): EqParams =
        copy(bands = bands.mapIndexed { i, b -> if (i == index) transform(b) else b })

    /** Gain the engine actually receives: Basic mode only uses the bass, mid and treble bands. */
    fun effectiveGainDb(index: Int): Float =
        if (pro || index == BASS || index == MID || index == TREBLE) bands[index].gainDb else 0f

    companion object {
        const val BAND_COUNT = 5
        const val BASS = 0
        const val MID = 2
        const val TREBLE = 4
        const val GAIN_RANGE = 15f

        /** Flat curve, for the "reset" button of the equaliser. */
        val FLAT_BANDS = listOf(
            EqBand(100f, 0f, 0.71f),
            EqBand(300f, 0f, 1f),
            EqBand(1000f, 0f, 1f),
            EqBand(3000f, 0f, 1f),
            EqBand(8000f, 0f, 0.71f),
        )

        /** Studio vocal curve: less rumble and boxiness, more presence and air. */
        val DEFAULT_BANDS = listOf(
            EqBand(100f, -2f, 0.71f),
            EqBand(300f, -1.5f, 1f),
            EqBand(1000f, 0f, 1f),
            EqBand(3000f, 2f, 1f),
            EqBand(8000f, 2.5f, 0.71f),
        )
        val BAND_NAMES = listOf("Trầm", "Ấm", "Giữa", "Sáng", "Cao")
    }
}

data class TunerParams(
    /** On by default: it stays idle until the music's key is known and only acts on held notes. */
    val correct: Boolean = true,
    /** 0 = C ... 11 = B. This is the effective key the engine corrects to. */
    val keyRoot: Int = 0,
    val scale: ScaleKind = ScaleKind.Major,
    /** 0 = instant (robot effect), 400 = very natural. */
    val retuneMs: Float = 80f,
    val amount: Float = 0.85f,
    /** How far the backing track sits from A = 440 Hz, so the note grid matches the music. */
    val tuningCents: Float = 0f,
)

data class HarmonyParams(
    val enabled: Boolean = false,
    val thirdLevel: Float = 0.6f,
    val fifthLevel: Float = 0.5f,
)

data class ReverbParams(
    val enabled: Boolean = true,
    val size: Float = 0.5f,
    val damp: Float = 0.5f,
    val mix: Float = 0.2f,
)

/** Result of the key detector for one source (the singer or the backing track). */
data class DetectedKey(
    val valid: Boolean = false,
    val root: Int = 0,
    val minor: Boolean = false,
    val score: Float = 0f,
    val seconds: Float = 0f,
    /** Offset of the source from A = 440 Hz in cents (only measured for the backing track). */
    val tuningCents: Float = 0f,
) {
    val scale: ScaleKind get() = if (minor) ScaleKind.Minor else ScaleKind.Major
    val name: String get() = NoteNames.key(root, minor)

    /** The relative key shares every note, e.g. C major and A minor. */
    val relativeName: String get() = NoteNames.relativeKey(root, minor)
}

data class Analysis(
    val voice: DetectedKey = DetectedKey(),
    val backing: DetectedKey = DetectedKey(),
) {
    /**
     * The key Auto-Tune follows: the one heard in the music. The singer's own key is never used,
     * because tuning a voice to a key derived from that same voice only chases its own mistakes
     * (and turns plain speech into jumping notes).
     */
    val best: DetectedKey? get() = if (backing.valid) backing else null

    companion object {
        const val FLOATS = 11

        internal fun from(v: FloatArray): Analysis = Analysis(
            voice = DetectedKey(v[0] > 0.5f, v[1].toInt().coerceIn(0, 11), v[2] > 0.5f, v[3], v[4]),
            backing = DetectedKey(v[5] > 0.5f, v[6].toInt().coerceIn(0, 11), v[7] > 0.5f, v[8], v[9], v[10]),
        )
    }
}

object NoteNames {
    private val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun pitchClass(root: Int): String = names[((root % 12) + 12) % 12]

    fun key(root: Int, minor: Boolean): String = pitchClass(root) + if (minor) "m" else ""

    /** C -> "Am", Am -> "C": the key with the same notes. */
    fun relativeKey(root: Int, minor: Boolean): String =
        if (minor) key(Math.floorMod(root + 3, 12), false) else key(Math.floorMod(root + 9, 12), true)

    /** MIDI 69 -> "A4". */
    fun note(midi: Int): String = pitchClass(midi) + (Math.floorDiv(midi, 12) - 1)
}

/** Everything the engine's rack and effects need, so a preset or a restart can push it in one go. */
data class RackState(
    val gate: GateParams = GateParams(),
    val compressor: CompressorParams = CompressorParams(),
    val eq: EqParams = EqParams(),
    val tuner: TunerParams = TunerParams(),
    val followKey: Boolean = true,
    val keyShift: Int = 0,
    val harmony: HarmonyParams = HarmonyParams(),
    val reverb: ReverbParams = ReverbParams(),
    val mixer: MixerState = MixerState(),
)
