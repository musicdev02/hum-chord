package com.musicdev02.humchord.dsp

import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.MusicTheory
import kotlin.math.max
import kotlin.math.round

/** A sung note before beat-quantisation (times in seconds). */
data class RawNote(
    val midi: Int,
    /** Median fractional MIDI of the segment (kept for debugging/tests). */
    val midiDouble: Double,
    val startSec: Double,
    val durationSec: Double
)

/**
 * Converts YIN pitch frames into quantized MIDI notes:
 * voiced segmentation → median pitch → drop blips → snap start/duration to
 * the nearest eighth-note at the given BPM (minimum one eighth).
 */
object NoteQuantizer {

    const val MIN_NOTE_SEC = 0.09
    const val MIN_VOICED_FRAMES = 3
    const val MAX_GAP_SEC = 0.18

    /** Segment voiced frames into raw notes (seconds, not yet normalised). */
    fun segmentFrames(frames: List<PitchFrame>): List<RawNote> {
        if (frames.isEmpty()) return emptyList()
        val step = typicalStepSec(frames)
        val out = mutableListOf<RawNote>()
        val current = mutableListOf<PitchFrame>()

        fun flush() {
            if (current.size >= MIN_VOICED_FRAMES) {
                val startSec = current.first().timestampSec
                val endSec = current.last().timestampSec + step
                val durationSec = endSec - startSec
                if (durationSec >= MIN_NOTE_SEC) {
                    val midis = current.map { it.midi }.sorted()
                    val medianMidi = midis[midis.size / 2]
                    out += RawNote(
                        midi = MusicTheory.nearestMidi(medianMidi),
                        midiDouble = medianMidi,
                        startSec = startSec,
                        durationSec = durationSec
                    )
                }
            }
            current.clear()
        }

        for (frame in frames) {
            val gap = if (current.isEmpty()) 0.0 else frame.timestampSec - current.last().timestampSec
            val sameNote = current.isNotEmpty() &&
                MusicTheory.nearestMidi(frame.midi) == MusicTheory.nearestMidi(current.last().midi) &&
                MusicTheory.nearestMidi(frame.midi) == MusicTheory.nearestMidi(current.first().midi)
            if (frame.isVoiced && (current.isEmpty() || (sameNote && gap <= MAX_GAP_SEC))) {
                current += frame
            } else if (frame.isVoiced) {
                flush()
                current += frame
            } else if (gap > MAX_GAP_SEC) {
                flush()
            }
            // short unvoiced gaps inside a note are tolerated (consonants, breaths)
        }
        flush()
        return out
    }

    /**
     * Quantize raw notes to beats at [bpm]. Start times are normalised so the
     * first note begins at beat 0, snapped to the nearest eighth note.
     */
    fun quantize(rawNotes: List<RawNote>, bpm: Double): List<MelodyNote> {
        if (rawNotes.isEmpty()) return emptyList()
        val safeBpm = bpm.coerceIn(30.0, 300.0)
        val secPerBeat = 60.0 / safeBpm
        val originSec = rawNotes.first().startSec
        val quantized = rawNotes.map { raw ->
            val startBeat = snapEighth((raw.startSec - originSec) / secPerBeat)
            val durBeats = max(0.5, snapEighth(raw.durationSec / secPerBeat))
            MelodyNote(
                midi = raw.midi,
                startBeat = startBeat,
                durationBeats = durBeats,
                startSec = raw.startSec - originSec,
                durationSec = raw.durationSec
            )
        }
        // Merge adjacent same-pitch notes that quantization made contiguous.
        val merged = mutableListOf<MelodyNote>()
        for (note in quantized) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.midi == note.midi && kotlin.math.abs(prev.endBeat - note.startBeat) < 0.01) {
                merged[merged.lastIndex] = prev.copy(durationBeats = prev.durationBeats + note.durationBeats)
            } else {
                merged += note
            }
        }
        return merged
    }

    /** One-shot: frames + BPM -> quantized notes. */
    fun quantizeFrames(frames: List<PitchFrame>, bpm: Double): List<MelodyNote> =
        quantize(segmentFrames(frames), bpm)

    private fun snapEighth(beats: Double): Double = round(beats * 2.0) / 2.0

    private fun typicalStepSec(frames: List<PitchFrame>): Double {
        val diffs = frames.zipWithNext { a, b -> b.timestampSec - a.timestampSec }
            .filter { it > 0.0 && it < 0.5 }
        if (diffs.isEmpty()) return 0.046 // ~2048 samples @ 44.1 kHz
        val sorted = diffs.sorted()
        return sorted[sorted.size / 2]
    }
}
