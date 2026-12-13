package com.musicdev02.humchord.music

import com.musicdev02.humchord.model.ChordSpec
import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.KeyMode
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** Music-theory primitives: pitch classes, scales, diatonic chord building. */
object MusicTheory {

    val SHARP_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** Display names preferring flats in flat keys (pc -> name). */
    private val DISPLAY_NAMES = listOf(
        "C", "D♭", "D", "E♭", "E", "F", "G♭", "G", "A♭", "A", "B♭", "B"
    )

    val MAJOR_INTERVALS = listOf(0, 2, 4, 5, 7, 9, 11)
    val MINOR_INTERVALS = listOf(0, 2, 3, 5, 7, 8, 10) // natural minor

    fun pitchClass(midi: Int): Int = ((midi % 12) + 12) % 12

    fun noteName(pc: Int): String = SHARP_NAMES[((pc % 12) + 12) % 12]

    fun displayName(pc: Int): String = DISPLAY_NAMES[((pc % 12) + 12) % 12]

    /** e.g. midi 61 -> "C#4", 60 -> "C4". */
    fun midiName(midi: Int): String {
        val octave = midi / 12 - 1
        return "${noteName(pitchClass(midi))}$octave"
    }

    fun keyName(key: DetectedKey): String =
        "${displayName(key.rootPitchClass)} ${if (key.mode == KeyMode.MAJOR) "major" else "minor"}"

    fun midiToFreq(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)

    fun freqToMidi(freqHz: Double): Double {
        require(freqHz > 0.0)
        return 69.0 + 12.0 * log2(freqHz / 440.0)
    }

    fun scaleIntervals(mode: KeyMode): List<Int> =
        if (mode == KeyMode.MAJOR) MAJOR_INTERVALS else MINOR_INTERVALS

    fun scalePitchClasses(key: DetectedKey): List<Int> =
        scaleIntervals(key.mode).map { (key.rootPitchClass + it) % 12 }

    /** Pitch class of a 1-based scale degree (wraps for degrees > 7). */
    fun degreePitchClass(key: DetectedKey, degree: Int): Int {
        val scale = scalePitchClasses(key)
        return scale[((degree - 1) % 7 + 7) % 7]
    }

    /**
     * Diatonic chord built by stacking thirds inside the scale.
     * Quality (suffix) is derived from the actual intervals, so diminished /
     * dominant qualities emerge naturally (e.g. vii° in major, V7 in major).
     */
    fun chordForDegree(key: DetectedKey, degree: Int, seventh: Boolean): ChordSpec {
        val d = ((degree - 1) % 7 + 7) % 7 // 0-based
        val scale = scalePitchClasses(key)
        fun scalePc(offset: Int): Int = scale[(d + offset) % 7] // offset in scale steps (thirds)
        val rootPc = scalePc(0)
        val pcs = mutableListOf(rootPc, scalePc(2), scalePc(4))
        if (seventh) pcs += scalePc(6)
        val intervals = pcs.map { pc -> ((pc - rootPc) % 12 + 12) % 12 }
        val rootMidi = 60 + rootPc // around middle C
        return ChordSpec(
            name = chordName(rootPc, intervals, seventh),
            rootPitchClass = rootPc,
            rootMidi = rootMidi,
            pitchClasses = pcs,
            intervals = intervals,
            degree = d + 1,
            isSeventh = seventh
        )
    }

    fun allDiatonicChords(key: DetectedKey, seventh: Boolean): List<ChordSpec> =
        (1..7).map { chordForDegree(key, it, seventh) }

    fun chordName(rootPc: Int, intervals: List<Int>, seventh: Boolean): String {
        val root = noteName(rootPc)
        val third = intervals.getOrElse(1) { 4 }
        val fifth = intervals.getOrElse(2) { 7 }
        val triadSuffix = when {
            fifth == 6 && third == 3 -> "dim"
            fifth == 8 && third == 4 -> "aug"
            third == 3 && fifth == 7 -> "m"
            third == 4 && fifth == 7 -> ""
            else -> ""
        }
        if (!seventh) return root + triadSuffix
        val seventhInterval = intervals.getOrElse(3) { 11 }
        val seventhSuffix = when {
            // half-diminished: minor triad, flat fifth handled by triad... (m7b5)
            triadSuffix == "dim" -> "m7b5"
            triadSuffix == "m" && seventhInterval == 10 -> "m7"
            triadSuffix == "m" && seventhInterval == 11 -> "mMaj7"
            triadSuffix == "" && seventhInterval == 10 -> "7"      // dominant
            triadSuffix == "" && seventhInterval == 11 -> "maj7"
            triadSuffix == "m" -> "m7"
            else -> if (seventhInterval == 10) "7" else "maj7"
        }
        // For diminished triads the "m7b5" suffix already replaces 'dim'.
        return if (triadSuffix == "dim") root + seventhSuffix else root + triadSuffix + seventhSuffix
    }

    /** Nearest MIDI note for a (possibly fractional) pitch. */
    fun nearestMidi(midiDouble: Double): Int = midiDouble.roundToInt()
}

