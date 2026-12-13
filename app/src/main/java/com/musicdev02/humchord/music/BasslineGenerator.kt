package com.musicdev02.humchord.music

import com.musicdev02.humchord.model.BassNote
import com.musicdev02.humchord.model.ChordProgression
import com.musicdev02.humchord.model.ProgressionStyle

/**
 * Root-based basslines matched to each progression style (4/4 assumed):
 * - Pop: driving eighth-note roots
 * - Emotional: half-note root → fifth
 * - Jazzy: walking quarters root–3rd–5th–chromatic approach into the next bar
 */
object BasslineGenerator {

    fun generate(progression: ChordProgression): List<BassNote> {
        val out = mutableListOf<BassNote>()
        progression.bars.forEachIndexed { index, barChord ->
            val chord = barChord.chord
            val barStart = index * ChordProgressionGenerator.BEATS_PER_BAR
            val rootMidi = bassRootMidi(chord.rootPitchClass)
            when (progression.style) {
                ProgressionStyle.POP -> {
                    repeat(8) { step ->
                        out += BassNote(
                            midi = rootMidi,
                            startBeat = barStart + step * 0.5,
                            durationBeats = 0.5,
                            isRoot = step == 0
                        )
                    }
                }
                ProgressionStyle.EMOTIONAL -> {
                    out += BassNote(rootMidi, barStart, 2.0, isRoot = true)
                    out += BassNote(rootMidi + 7, barStart + 2.0, 2.0, isRoot = false)
                }
                ProgressionStyle.JAZZY -> {
                    val third = chord.intervals.getOrElse(1) { 4 }
                    val fifth = chord.intervals.getOrElse(2) { 7 }
                    val nextBar = progression.bars.getOrNull(index + 1)
                    val approach = if (nextBar != null) {
                        bassRootMidi(nextBar.chord.rootPitchClass) - 1 // chromatic approach from below
                    } else {
                        rootMidi + fifth + 2 // turnaround: step above the fifth
                    }
                    val walking = listOf(rootMidi, rootMidi + third, rootMidi + fifth, approach)
                    walking.forEachIndexed { step, midi ->
                        out += BassNote(midi, barStart + step * 1.0, 1.0, isRoot = step == 0)
                    }
                }
            }
        }
        return out
    }

    /** Bass root in octave 2 (C2 = MIDI 36 .. B2 = 47). */
    fun bassRootMidi(rootPitchClass: Int): Int = 36 + ((rootPitchClass % 12) + 12) % 12
}
