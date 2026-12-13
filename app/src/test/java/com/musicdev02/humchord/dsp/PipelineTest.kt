package com.musicdev02.humchord.dsp

import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.music.MusicTheory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineTest {

    /** Frames for a C-major scale sung at exactly 120 BPM (0.5 s per note). */
    private fun scaleFrames(): List<PitchFrame> {
        val midis = listOf(60, 62, 64, 65, 67, 69, 71, 72)
        val frames = mutableListOf<PitchFrame>()
        midis.forEachIndexed { noteIndex, midi ->
            val freq = MusicTheory.midiToFreq(midi.toDouble())
            repeat(10) { step ->
                frames += PitchFrame(
                    timestampSec = noteIndex * 0.5 + step * 0.05,
                    frequencyHz = freq,
                    confidence = 0.95,
                    rms = 0.3,
                    midi = midi.toDouble()
                )
            }
        }
        return frames
    }

    @Test
    fun endToEndAnalysis() {
        val result = MelodyAnalysisPipeline.analyze(scaleFrames())
        assertEquals(listOf(60, 62, 64, 65, 67, 69, 71, 72), result.notes.map { it.midi })
        assertEquals(120.0, result.bpm, 0.01)
        assertEquals(0, result.key.rootPitchClass)
        assertEquals(KeyMode.MAJOR, result.key.mode)
        assertEquals(3, result.progressions.size)
        assertTrue(result.progressions.all { it.bassline.isNotEmpty() })
        assertTrue(result.progressions.all { it.progression.bars.size >= 2 })
    }

    @Test
    fun manualOverridesWin() {
        val result = MelodyAnalysisPipeline.analyze(
            scaleFrames(),
            overrideKey = com.musicdev02.humchord.model.DetectedKey(9, KeyMode.MINOR),
            overrideBpm = 90.0
        )
        assertEquals(9, result.key.rootPitchClass)
        assertEquals(KeyMode.MINOR, result.key.mode)
        assertEquals(90.0, result.bpm, 0.0)
        // At 90 BPM a 0.5 s note quantizes to 0.75 beats -> snapped to nearest eighth (0.5 or 1.0).
        assertTrue(result.notes.all { it.durationBeats == 0.5 || it.durationBeats == 1.0 })
    }
}
