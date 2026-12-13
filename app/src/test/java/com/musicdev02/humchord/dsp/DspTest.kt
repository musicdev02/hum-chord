package com.musicdev02.humchord.dsp

import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.MusicTheory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PitchDetectorTest {

    private fun sine(freq: Double, samples: Int = 4096, sr: Int = 44100, amplitude: Double = 0.5): DoubleArray =
        DoubleArray(samples) { i -> amplitude * sin(2 * PI * freq * i / sr) }

    @Test
    fun detectsPureTones() {
        val detector = YinPitchDetector()
        for (freq in listOf(130.81, 196.0, 261.63, 329.63, 440.0)) {
            val result = detector.detect(sine(freq))
            assertTrue("freq $freq -> voiced (conf=${result.confidence})", result.isVoiced)
            assertEquals("freq $freq", freq, result.frequencyHz, freq * 0.02)
            assertTrue("freq $freq confidence", result.confidence > 0.75)
        }
    }

    @Test
    fun silenceIsUnvoiced() {
        val result = YinPitchDetector().detect(DoubleArray(4096))
        assertFalse(result.isVoiced)
        assertEquals(0.0, result.frequencyHz, 0.0)
    }
}

class NoteQuantizerTest {

    private fun frames(vararg segments: Triple<Double, Double, Double>): List<PitchFrame> {
        // (midiDouble, startSec, durationSec); frames every 50 ms, silence frames have midi 0.
        val out = mutableListOf<PitchFrame>()
        for ((midi, start, dur) in segments) {
            var t = start
            while (t < start + dur - 1e-9) {
                val voiced = midi > 0.0
                out += PitchFrame(
                    timestampSec = t,
                    frequencyHz = if (voiced) MusicTheory.midiToFreq(midi) else 0.0,
                    confidence = if (voiced) 0.95 else 0.0,
                    rms = if (voiced) 0.3 else 0.0,
                    midi = midi
                )
                t += 0.05
            }
        }
        return out.sortedBy { it.timestampSec }
    }

    @Test
    fun segmentsAndQuantizesAt120Bpm() {
        val frames = frames(
            Triple(0.0, 0.0, 0.20),      // leading silence
            Triple(60.0, 0.20, 0.50),    // C4 for one beat at 120 BPM
            Triple(64.0, 0.70, 0.50),    // E4, one beat
            Triple(67.0, 1.20, 1.00),    // G4, two beats
            Triple(0.0, 2.20, 0.30)
        )
        val notes = NoteQuantizer.quantizeFrames(frames, bpm = 120.0)
        assertEquals(listOf(60, 64, 67), notes.map { it.midi })
        assertEquals(listOf(0.0, 1.0, 2.0), notes.map { it.startBeat })
        assertEquals(listOf(1.0, 1.0, 2.0), notes.map { it.durationBeats })
    }

    @Test
    fun shortBlipsAreDropped() {
        val frames = frames(
            Triple(60.0, 0.0, 0.50),
            Triple(72.0, 0.50, 0.05), // single frame blip
            Triple(62.0, 0.55, 0.50)
        )
        val notes = NoteQuantizer.quantizeFrames(frames, bpm = 120.0)
        assertEquals(listOf(60, 62), notes.map { it.midi })
    }
}

class KeyAndBpmTest {

    private fun note(midi: Int, start: Double, dur: Double = 1.0) =
        MelodyNote(midi, start, dur, startSec = start * 0.5, durationSec = dur * 0.5)

    @Test
    fun findsCMajor() {
        val scale = listOf(60, 62, 64, 65, 67, 69, 71, 72)
        val notes = scale.mapIndexed { i, m -> note(m, i.toDouble()) }
        val key = KeyFinder.findKey(notes)
        assertEquals(0, key.rootPitchClass)
        assertEquals(com.musicdev02.humchord.model.KeyMode.MAJOR, key.mode)
        assertTrue(key.confidence > 0.5)
    }

    @Test
    fun findsAMinor() {
        val scale = listOf(57, 59, 60, 62, 64, 65, 67, 69)
        val notes = scale.mapIndexed { i, m -> note(m, i.toDouble()) }
        val key = KeyFinder.findKey(notes)
        assertEquals(9, key.rootPitchClass)
        assertEquals(com.musicdev02.humchord.model.KeyMode.MINOR, key.mode)
    }

    @Test
    fun estimatesBpmFromOnsets() {
        assertEquals(120.0, BpmEstimator.estimateFromOnsets(listOf(0.0, 0.5, 1.0, 1.5, 2.0)), 0.01)
        assertEquals(80.0, BpmEstimator.estimateFromOnsets(listOf(0.0, 0.75, 1.5, 2.25)), 0.01)
        // 150 BPM onsets (0.4 s) stay in range; 240 folds down to 120.
        assertEquals(150.0, BpmEstimator.estimateFromOnsets(listOf(0.0, 0.4, 0.8, 1.2)), 0.01)
        assertEquals(120.0, BpmEstimator.estimateFromOnsets(listOf(0.0, 0.25, 0.5, 0.75)), 0.01)
    }

    @Test
    fun tapTempo() {
        assertEquals(100.0, BpmEstimator.estimateFromTaps(listOf(0.0, 0.6, 1.2, 1.8)), 0.01)
        assertEquals(100.0, BpmEstimator.estimateFromTaps(emptyList()), 0.01) // default
    }
}
