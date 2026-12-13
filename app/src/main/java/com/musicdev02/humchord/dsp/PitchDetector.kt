package com.musicdev02.humchord.dsp

import kotlin.math.abs

/** One analysis frame of a recording. */
data class PitchFrame(
    val timestampSec: Double,
    val frequencyHz: Double,   // 0.0 when unvoiced
    val confidence: Double,    // 0..1 (1 - YIN cumulative-mean-normalised difference)
    val rms: Double,           // 0..1 amplitude energy of the frame
    val midi: Double = 0.0     // fractional MIDI when voiced, else 0.0
) {
    val isVoiced: Boolean get() = frequencyHz > 0.0 && confidence >= VOICED_CONFIDENCE

    companion object {
        const val VOICED_CONFIDENCE = 0.80
    }
}

data class PitchResult(
    val frequencyHz: Double,
    val confidence: Double,
    val rms: Double
) {
    val isVoiced: Boolean get() = frequencyHz > 0.0 && confidence >= PitchFrame.VOICED_CONFIDENCE
}

interface PitchDetector {
    fun detect(samples: FloatArray): PitchResult
}

/**
 * YIN monophonic pitch detector (de Cheveigné & Kawahara, 2002).
 *
 * Pure Kotlin and Android-free so it can be unit-tested on the JVM with
 * synthetic tones. Designed for sung/hummed fundamentals (~65–800 Hz).
 */
class YinPitchDetector(
    private val sampleRate: Int = 44100,
    private val minFreqHz: Double = 65.0,
    private val maxFreqHz: Double = 800.0,
    private val absoluteThreshold: Double = 0.15,
    private val rmsThreshold: Double = 0.012
) : PitchDetector {
    private val minPeriod: Int = (sampleRate / maxFreqHz).toInt().coerceAtLeast(2)
    private val maxPeriod: Int = (sampleRate / minFreqHz).toInt()

    /** Detect pitch in one PCM frame (samples in -1f..1f). */
    override fun detect(samples: FloatArray): PitchResult = detect(samples.map { it.toDouble() }.toDoubleArray())

    fun detect(samples: DoubleArray): PitchResult {
        val rms = rms(samples)
        if (samples.size < maxPeriod + minPeriod || rms < rmsThreshold) {
            return PitchResult(0.0, 0.0, rms)
        }
        val window = samples.size - maxPeriod
        if (window <= minPeriod) return PitchResult(0.0, 0.0, rms)

        // 1) Difference function d(tau) = sum_j (x_j - x_{j+tau})^2
        val diff = DoubleArray(maxPeriod + 1)
        for (tau in 1..maxPeriod) {
            var sum = 0.0
            for (j in 0 until window) {
                val d = samples[j] - samples[j + tau]
                sum += d * d
            }
            diff[tau] = sum
        }

        // 2) Cumulative mean normalised difference d'(tau)
        val cmnd = DoubleArray(maxPeriod + 1)
        cmnd[0] = 1.0
        var running = 0.0
        for (tau in 1..maxPeriod) {
            running += diff[tau]
            cmnd[tau] = if (running == 0.0) 1.0 else diff[tau] * tau / running
        }

        // 3) Absolute-threshold step: first local min below threshold, then
        //    walk forward while the CMND keeps decreasing (best sub-threshold min).
        var tau = -1
        var t = minPeriod
        while (t < maxPeriod) {
            if (cmnd[t] < absoluteThreshold) {
                while (t + 1 < maxPeriod && cmnd[t + 1] < cmnd[t]) t++
                tau = t
                break
            }
            t++
        }
        if (tau == -1) {
            // Fall back to the global minimum in range.
            tau = minPeriod
            for (i in minPeriod..maxPeriod) if (cmnd[i] < cmnd[tau]) tau = i
        }

        // 4) Parabolic interpolation around tau for sub-sample period.
        val refinedTau = parabolicInterpolation(cmnd, tau)
        val freq = sampleRate / refinedTau
        val confidence = (1.0 - cmnd[tau]).coerceIn(0.0, 1.0)
        if (freq < minFreqHz || freq > maxFreqHz || !freq.isFinite()) {
            return PitchResult(0.0, confidence, rms)
        }
        return PitchResult(freq, confidence, rms)
    }

    private fun parabolicInterpolation(cmnd: DoubleArray, tau: Int): Double {
        if (tau <= 0 || tau >= cmnd.size - 1) return tau.toDouble()
        val a = cmnd[tau - 1]
        val b = cmnd[tau]
        val c = cmnd[tau + 1]
        val denom = a + c - 2.0 * b
        if (abs(denom) < 1e-12) return tau.toDouble()
        val shift = 0.5 * (a - c) / denom
        return tau + shift.coerceIn(-0.5, 0.5)
    }

    private fun rms(samples: DoubleArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) sum += s * s
        return kotlin.math.sqrt(sum / samples.size)
    }
}
