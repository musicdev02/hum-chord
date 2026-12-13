package com.musicdev02.humchord.music

import com.musicdev02.humchord.model.BarChord
import com.musicdev02.humchord.model.ChordProgression
import com.musicdev02.humchord.model.ChordSpec
import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.model.ProgressionStyle

/**
 * Rule-based, melody-aware chord-progression generator.
 *
 * Each style is a diatonic degree template (repeated every 4 bars). Per bar,
 * the template chord is scored against the melody notes in that bar; it is
 * kept when it fits reasonably (>= 50% of melody duration is chord tones),
 * otherwise the best-fitting diatonic chord is substituted. This keeps the
 * three styles distinct and coherent while still following what was sung.
 * Jazzy uses 7th chords throughout; Emotional leans on the relative minor;
 * Pop uses plain triads.
 */
object ChordProgressionGenerator {

    const val BEATS_PER_BAR = 4.0

    /** Template chords fitting at least this share of the bar's melody are kept. */
    private const val TEMPLATE_KEEP_SCORE = 0.50

    fun templates(style: ProgressionStyle, mode: KeyMode): List<Int> = when (mode) {
        KeyMode.MAJOR -> when (style) {
            ProgressionStyle.POP -> listOf(1, 5, 6, 4)        // I–V–vi–IV
            ProgressionStyle.EMOTIONAL -> listOf(6, 4, 1, 5)  // vi–IV–I–V (relative-minor entry)
            ProgressionStyle.JAZZY -> listOf(2, 5, 1, 6)      // ii–V–I–vi with 7ths
        }
        KeyMode.MINOR -> when (style) {
            ProgressionStyle.POP -> listOf(1, 6, 3, 7)        // i–VI–III–VII
            ProgressionStyle.EMOTIONAL -> listOf(1, 4, 6, 5)  // i–iv–VI–v (minor-leaning)
            ProgressionStyle.JAZZY -> listOf(2, 5, 1, 4)      // iiø–V–i–iv with 7ths
        }
    }

    fun usesSeventh(style: ProgressionStyle): Boolean = style == ProgressionStyle.JAZZY

    fun generate(
        style: ProgressionStyle,
        key: DetectedKey,
        notes: List<MelodyNote>,
        numBars: Int
    ): ChordProgression {
        val seventh = usesSeventh(style)
        val template = templates(style, key.mode)
        val candidates = MusicTheory.allDiatonicChords(key, seventh)
        val bars = (0 until numBars).map { bar ->
            val templateDegree = template[bar % template.size]
            val templateChord = candidates.first { it.degree == templateDegree }
            val melodyInBar = notesInBar(notes, bar)
            val chord = if (melodyInBar.isEmpty()) {
                templateChord
            } else {
                val templateScore = fitScore(templateChord, melodyInBar)
                if (templateScore >= TEMPLATE_KEEP_SCORE) {
                    templateChord
                } else {
                    candidates.maxByOrNull { fitScore(it, melodyInBar) } ?: templateChord
                }
            }
            BarChord(bar, chord)
        }
        return ChordProgression(style, bars, key)
    }

    /** All three style variations for the same melody/key. */
    fun generateAll(
        key: DetectedKey,
        notes: List<MelodyNote>,
        numBars: Int
    ): List<ChordProgression> =
        ProgressionStyle.entries.map { generate(it, key, notes, numBars) }

    /**
     * Ranked diatonic alternatives for one bar (best melody fit first) —
     * used by tap-bar-to-cycle. The current chord is excluded.
     */
    fun alternativesForBar(
        key: DetectedKey,
        style: ProgressionStyle,
        notes: List<MelodyNote>,
        barIndex: Int,
        currentChord: ChordSpec
    ): List<ChordSpec> {
        val melodyInBar = notesInBar(notes, barIndex)
        return MusicTheory.allDiatonicChords(key, usesSeventh(style))
            .filter { it.name != currentChord.name }
            .sortedByDescending { fitScore(it, melodyInBar) }
    }

    fun notesInBar(notes: List<MelodyNote>, barIndex: Int): List<MelodyNote> {
        val start = barIndex * BEATS_PER_BAR
        val end = start + BEATS_PER_BAR
        return notes.filter { it.startBeat < end && it.endBeat > start }
    }

    /**
     * Normalised fit score in [0,1]: duration-weighted share of melody notes
     * whose pitch class is a chord tone (scale tones outside the chord score 0).
     */
    fun fitScore(chord: ChordSpec, melodyInBar: List<MelodyNote>): Double {
        if (melodyInBar.isEmpty()) return 0.0
        val total = melodyInBar.sumOf { it.durationBeats.coerceAtLeast(0.1) }
        if (total <= 0.0) return 0.0
        val chordToneWeight = melodyInBar
            .filter { MusicTheory.pitchClass(it.midi) in chord.pitchClasses }
            .sumOf { it.durationBeats.coerceAtLeast(0.1) }
        return chordToneWeight / total
    }

    /** Number of 4/4 bars needed for [notes], at least [minimum] (one loop). */
    fun barsForNotes(notes: List<MelodyNote>, minimum: Int = 4): Int {
        val endBeat = notes.maxOfOrNull { it.endBeat } ?: 0.0
        val needed = kotlin.math.ceil(endBeat / BEATS_PER_BAR).toInt()
        return maxOf(minimum, needed)
    }
}
