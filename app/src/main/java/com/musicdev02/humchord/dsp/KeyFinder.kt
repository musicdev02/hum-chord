package com.musicdev02.humchord.dsp

import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.MusicTheory
import kotlin.math.sqrt

/**
 * Krumhansl–Schmuckler key finding: correlate the duration-weighted
 * pitch-class histogram of the melody against all 24 key profiles
 * (12 major + 12 natural minor) with the Pearson correlation coefficient.
 */
object KeyFinder {

    // Krumhansl & Kessler (1982) profiles, index 0 = tonic.
    private val MAJOR_PROFILE = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR_PROFILE = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    fun histogram(notes: List<MelodyNote>): DoubleArray {
        val hist = DoubleArray(12)
        for (n in notes) {
            val weight = if (n.durationBeats > 0.0) n.durationBeats else n.durationSec.coerceAtLeast(0.05)
            hist[MusicTheory.pitchClass(n.midi)] += weight
        }
        return hist
    }

    fun findKey(notes: List<MelodyNote>): DetectedKey {
        if (notes.isEmpty()) return DetectedKey(0, KeyMode.MAJOR, 0.0)
        val hist = histogram(notes)
        if (hist.sum() == 0.0) return DetectedKey(0, KeyMode.MAJOR, 0.0)

        var best = DetectedKey(0, KeyMode.MAJOR, -1.0)
        for (root in 0..11) {
            for (mode in KeyMode.entries) {
                val profile = profileFor(root, mode)
                val corr = pearson(hist, profile)
                if (corr > best.confidence) {
                    best = DetectedKey(root, mode, corr.coerceIn(0.0, 1.0))
                }
            }
        }
        return best
    }

    private fun profileFor(root: Int, mode: KeyMode): DoubleArray {
        val base = if (mode == KeyMode.MAJOR) MAJOR_PROFILE else MINOR_PROFILE
        return DoubleArray(12) { pc -> base[((pc - root) % 12 + 12) % 12] }
    }

    internal fun pearson(a: DoubleArray, b: DoubleArray): Double {
        val n = minOf(a.size, b.size)
        if (n == 0) return 0.0
        val meanA = a.take(n).average()
        val meanB = b.take(n).average()
        var num = 0.0
        var denA = 0.0
        var denB = 0.0
        for (i in 0 until n) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            num += da * db
            denA += da * da
            denB += db * db
        }
        val den = sqrt(denA * denB)
        return if (den == 0.0) 0.0 else num / den
    }
}
