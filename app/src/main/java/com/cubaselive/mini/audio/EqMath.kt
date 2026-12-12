package com.cubaselive.mini.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Frequency response of [EqParams] for drawing the curve. Same formulas as `Biquad.h` (RBJ cookbook). */
internal object EqMath {
    private const val SAMPLE_RATE = 48_000.0
    const val F_MIN = 20.0
    const val F_MAX = 20_000.0

    /** Frequency of point [i] out of [n], log-spaced from 20 Hz to 20 kHz. */
    fun frequencyAt(i: Int, n: Int): Double = F_MIN * (F_MAX / F_MIN).pow(i.toDouble() / (n - 1))

    fun curveDb(eq: EqParams, points: Int): FloatArray {
        val out = FloatArray(points)
        if (!eq.enabled) return out
        val coefficients = List(EqParams.BAND_COUNT) { coefficientsFor(it, eq.bands[it], eq.effectiveGainDb(it)) }
        for (p in 0 until points) {
            val w = 2.0 * PI * frequencyAt(p, points) / SAMPLE_RATE
            var db = 0.0
            for (c in coefficients) {
                if (c != null) db += magnitudeDb(c, w)
            }
            out[p] = db.toFloat()
        }
        return out
    }

    /** [b0, b1, b2, a0, a1, a2], or null when the band does nothing. */
    private fun coefficientsFor(index: Int, band: EqBand, gainDb: Float): DoubleArray? {
        if (abs(gainDb) < 0.05f) return null
        val f = band.freqHz.toDouble().coerceIn(10.0, SAMPLE_RATE * 0.49)
        val w0 = 2.0 * PI * f / SAMPLE_RATE
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * max(band.q.toDouble(), 0.05))
        val a = 10.0.pow(gainDb / 40.0)
        return when (index) {
            EqParams.BASS -> {
                val beta = 2.0 * sqrt(a) * alpha
                doubleArrayOf(
                    a * ((a + 1) - (a - 1) * cw + beta),
                    2 * a * ((a - 1) - (a + 1) * cw),
                    a * ((a + 1) - (a - 1) * cw - beta),
                    (a + 1) + (a - 1) * cw + beta,
                    -2 * ((a - 1) + (a + 1) * cw),
                    (a + 1) + (a - 1) * cw - beta,
                )
            }
            EqParams.TREBLE -> {
                val beta = 2.0 * sqrt(a) * alpha
                doubleArrayOf(
                    a * ((a + 1) + (a - 1) * cw + beta),
                    -2 * a * ((a - 1) + (a + 1) * cw),
                    a * ((a + 1) + (a - 1) * cw - beta),
                    (a + 1) - (a - 1) * cw + beta,
                    2 * ((a - 1) - (a + 1) * cw),
                    (a + 1) - (a - 1) * cw - beta,
                )
            }
            else -> doubleArrayOf(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
        }
    }

    private fun magnitudeDb(c: DoubleArray, w: Double): Double {
        val b0 = c[0] / c[3]
        val b1 = c[1] / c[3]
        val b2 = c[2] / c[3]
        val a1 = c[4] / c[3]
        val a2 = c[5] / c[3]
        val cw = cos(w)
        val c2w = cos(2.0 * w)
        val num = b0 * b0 + b1 * b1 + b2 * b2 + 2.0 * (b0 * b1 + b1 * b2) * cw + 2.0 * b0 * b2 * c2w
        val den = 1.0 + a1 * a1 + a2 * a2 + 2.0 * (a1 + a1 * a2) * cw + 2.0 * a2 * c2w
        return 10.0 * log10(max(num, 1e-12) / max(den, 1e-12))
    }
}
