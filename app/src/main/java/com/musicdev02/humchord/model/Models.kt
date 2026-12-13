package com.musicdev02.humchord.model

/** Pure domain models (no Android types — usable from JVM unit tests). */

enum class KeyMode { MAJOR, MINOR }

data class DetectedKey(
    val rootPitchClass: Int, // 0 = C, 1 = C#, ..., 11 = B
    val mode: KeyMode,
    val confidence: Double = 0.0 // Pearson correlation of best profile, 0..1
) {
    init { require(rootPitchClass in 0..11) }
}

data class MelodyNote(
    val midi: Int,
    val startBeat: Double,
    val durationBeats: Double,
    val startSec: Double = 0.0,
    val durationSec: Double = 0.0
) {
    val endBeat: Double get() = startBeat + durationBeats
}

data class ChordSpec(
    val name: String,                 // e.g. "Am7", "Fmaj7", "G"
    val rootPitchClass: Int,
    val rootMidi: Int,                // chord root voiced around octave 4 (C4 = 60)
    val pitchClasses: List<Int>,      // ordered: root, 3rd, 5th[, 7th]
    val intervals: List<Int>,         // semitone intervals from root, aligned with pitchClasses
    val degree: Int,                  // 1-based scale degree in the key
    val isSeventh: Boolean = false
)

data class BarChord(val barIndex: Int, val chord: ChordSpec)

enum class ProgressionStyle(val displayName: String) {
    POP("Pop"),
    EMOTIONAL("Emotional"),
    JAZZY("Jazzy")
}

data class ChordProgression(
    val style: ProgressionStyle,
    val bars: List<BarChord>,
    val key: DetectedKey
) {
    fun display(): String = bars.joinToString(" → ") { it.chord.name }
}

data class BassNote(
    val midi: Int,
    val startBeat: Double,
    val durationBeats: Double,
    val isRoot: Boolean = true
)

data class GeneratedProgression(
    val progression: ChordProgression,
    val bassline: List<BassNote>
) {
    val style: ProgressionStyle get() = progression.style
    fun display(): String = progression.display()
}

/** A saved idea as used by the UI / repository (Room entity lives in data/db). */
data class HumIdea(
    val id: Long = 0,
    val title: String,
    val createdAtEpochMs: Long,
    val notes: List<MelodyNote>,
    val key: DetectedKey,
    val bpm: Double,
    val progression: GeneratedProgression
)
