package com.musicdev02.humchord.export

import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.ChordProgressionGenerator
import com.musicdev02.humchord.music.MusicTheory

/** Plain-text chord chart export. */
object TextExporter {

    fun chart(
        title: String,
        key: DetectedKey,
        bpm: Double,
        progression: GeneratedProgression,
        notes: List<MelodyNote>
    ): String {
        val sb = StringBuilder()
        sb.appendLine(title.ifBlank { "Untitled HumChord idea" })
        sb.appendLine("Key: ${MusicTheory.keyName(key)}   BPM: ${bpm.toInt()}   (4/4)")
        sb.appendLine()
        sb.appendLine("Chords (${progression.style.displayName}):")
        // 4 bars per line, like a paper chord chart.
        progression.progression.bars.chunked(4).forEach { line ->
            sb.appendLine("  | " + line.joinToString(" | ") { it.chord.name } + " |")
        }
        sb.appendLine()
        sb.appendLine("Bassline (roots per bar):")
        progression.progression.bars.chunked(4).forEach { line ->
            val roots = line.map { bar ->
                val barStart = bar.barIndex * ChordProgressionGenerator.BEATS_PER_BAR
                val firstBass = progression.bassline
                    .filter { it.startBeat >= barStart && it.startBeat < barStart + ChordProgressionGenerator.BEATS_PER_BAR }
                    .minByOrNull { it.startBeat }
                firstBass?.let { MusicTheory.noteName(MusicTheory.pitchClass(it.midi)) } ?: "?"
            }
            sb.appendLine("  | " + roots.joinToString(" | ") + " |")
        }
        sb.appendLine()
        sb.appendLine("Melody:")
        val bars = progression.progression.bars.size.coerceAtLeast(1)
        for (bar in 0 until bars) {
            val inBar = ChordProgressionGenerator.notesInBar(notes, bar)
            val names = inBar.joinToString(" ") { MusicTheory.midiName(it.midi) }
            sb.appendLine("  bar ${bar + 1}: ${names.ifEmpty { "—" }}")
        }
        return sb.toString()
    }
}
