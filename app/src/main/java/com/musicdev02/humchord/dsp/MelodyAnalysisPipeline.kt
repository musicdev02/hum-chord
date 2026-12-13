package com.musicdev02.humchord.dsp

import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.BasslineGenerator
import com.musicdev02.humchord.music.ChordProgressionGenerator

data class AnalysisResult(
    val notes: List<MelodyNote>,
    val key: DetectedKey,
    val bpm: Double,
    val progressions: List<GeneratedProgression>
)

/**
 * End-to-end analysis: pitch frames → raw notes → BPM (from raw onsets) →
 * beat-quantized notes → Krumhansl–Schmuckler key → 3 progression variations
 * with basslines. Pure Kotlin; run this on `Dispatchers.Default`.
 *
 * Optional [overrideKey]/[overrideBpm] implement the manual-override UI:
 * when set, detection is skipped for that parameter but the rest of the
 * pipeline (quantization grid, chords, bass) re-runs consistently.
 */
object MelodyAnalysisPipeline {

    fun analyze(
        frames: List<PitchFrame>,
        overrideKey: DetectedKey? = null,
        overrideBpm: Double? = null
    ): AnalysisResult {
        val rawNotes = NoteQuantizer.segmentFrames(frames)
        val bpm = overrideBpm?.coerceIn(30.0, 300.0)
            ?: BpmEstimator.estimateFromOnsets(rawNotes.map { it.startSec })
        val notes = NoteQuantizer.quantize(rawNotes, bpm)
        val key = overrideKey ?: KeyFinder.findKey(notes)
        return buildResult(notes, key, bpm)
    }

    /** Rebuild chords/bass from already-quantized notes (used after manual overrides). */
    fun buildResult(notes: List<MelodyNote>, key: DetectedKey, bpm: Double): AnalysisResult {
        val numBars = ChordProgressionGenerator.barsForNotes(notes)
        val progressions = ChordProgressionGenerator.generateAll(key, notes, numBars)
            .map { prog -> GeneratedProgression(prog, BasslineGenerator.generate(prog)) }
        return AnalysisResult(notes, key, bpm, progressions)
    }
}
