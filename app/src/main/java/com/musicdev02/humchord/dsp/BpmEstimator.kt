package com.musicdev02.humchord.dsp

/**
 * BPM estimation from note onsets (inter-onset interval median, folded into
 * a singable 60–170 BPM range) and tap-tempo arithmetic. Pure Kotlin.
 */
object BpmEstimator {

    const val MIN_BPM = 60.0
    const val MAX_BPM = 170.0
    const val DEFAULT_BPM = 100.0

    /** Fold any positive BPM into [MIN_BPM, MAX_BPM] by halving/doubling. */
    fun foldIntoRange(bpm: Double): Double {
        if (!bpm.isFinite() || bpm <= 0.0) return DEFAULT_BPM
        var b = bpm
        while (b < MIN_BPM) b *= 2.0
        while (b > MAX_BPM) b /= 2.0
        return b
    }

    /** Estimate BPM from a list of onset times in seconds. */
    fun estimateFromOnsets(onsetsSec: List<Double>): Double {
        val sorted = onsetsSec.sorted()
        val iois = sorted.zipWithNext { a, b -> b - a }
            .filter { it in 0.18..2.5 } // 24..333 BPM pre-fold; rejects double-trigger jitter
        if (iois.isEmpty()) return DEFAULT_BPM
        val medianIoi = median(iois)
        if (medianIoi <= 0.0) return DEFAULT_BPM
        return foldIntoRange(60.0 / medianIoi)
    }

    /** Tap tempo: timestamps of successive taps, in seconds (any monotonic clock). */
    fun estimateFromTaps(tapTimesSec: List<Double>): Double =
        estimateFromOnsets(tapTimesSec.takeLast(8))

    internal fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2.0
    }
}
