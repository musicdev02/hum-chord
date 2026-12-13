package com.musicdev02.humchord.music

import com.musicdev02.humchord.data.IdeaCodecs
import com.musicdev02.humchord.export.MidiExporter
import com.musicdev02.humchord.export.TextExporter
import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.model.ProgressionStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTheoryTest {

    private val cMajor = DetectedKey(0, KeyMode.MAJOR)
    private val aMinor = DetectedKey(9, KeyMode.MINOR)

    @Test
    fun pitchConversions() {
        assertEquals(69.0, MusicTheory.freqToMidi(440.0), 0.001)
        assertEquals(440.0, MusicTheory.midiToFreq(69.0), 0.001)
        assertEquals("C#4", MusicTheory.midiName(61))
        assertEquals("C4", MusicTheory.midiName(60))
        assertEquals(0, MusicTheory.pitchClass(60))
        assertEquals(9, MusicTheory.pitchClass(69))
    }

    @Test
    fun diatonicChordQualities() {
        val c = MusicTheory.chordForDegree(cMajor, 1, seventh = false)
        assertEquals("C", c.name); assertEquals(listOf(0, 4, 7), c.intervals)

        val am = MusicTheory.chordForDegree(cMajor, 6, seventh = false)
        assertEquals("Am", am.name); assertEquals(listOf(0, 3, 7), am.intervals)

        val cmaj7 = MusicTheory.chordForDegree(cMajor, 1, seventh = true)
        assertEquals("Cmaj7", cmaj7.name); assertEquals(listOf(0, 4, 7, 11), cmaj7.intervals)

        val g7 = MusicTheory.chordForDegree(cMajor, 5, seventh = true)
        assertEquals("G7", g7.name); assertEquals(listOf(0, 4, 7, 10), g7.intervals)

        val bdim = MusicTheory.chordForDegree(cMajor, 7, seventh = false)
        assertEquals("Bdim", bdim.name)

        val fInAm = MusicTheory.chordForDegree(aMinor, 6, seventh = false)
        assertEquals("F", fInAm.name)
        val amInAm = MusicTheory.chordForDegree(aMinor, 1, seventh = false)
        assertEquals("Am", amInAm.name); assertEquals(listOf(0, 3, 7), amInAm.intervals)
    }

    /** Melody arpeggiating C–G–Am–F, one bar each (1 beat per note). */
    private fun popMelody(): List<MelodyNote> {
        val bars = listOf(listOf(60, 64, 67, 72), listOf(59, 62, 67, 71), listOf(57, 60, 64, 69), listOf(53, 57, 60, 65))
        val out = mutableListOf<MelodyNote>()
        bars.forEachIndexed { bar, midis ->
            midis.forEachIndexed { i, midi ->
                val start = bar * 4.0 + i
                out += MelodyNote(midi, start, 1.0, startSec = start * 0.5, durationSec = 0.5)
            }
        }
        return out
    }

    @Test
    fun generatesThreeDistinctDiatonicVariations() {
        val notes = popMelody()
        val progressions = ChordProgressionGenerator.generateAll(cMajor, notes, numBars = 4)
        assertEquals(3, progressions.size)
        assertEquals(
            listOf(ProgressionStyle.POP, ProgressionStyle.EMOTIONAL, ProgressionStyle.JAZZY),
            progressions.map { it.style }
        )
        val scalePcs = MusicTheory.scalePitchClasses(cMajor).toSet()
        for (prog in progressions) {
            assertEquals(4, prog.bars.size)
            for (bar in prog.bars) {
                // Every chord tone stays inside the key.
                assertTrue(bar.chord.pitchClasses.all { it in scalePcs })
            }
        }
        // Pop follows its template exactly for this arpeggiated melody.
        assertEquals(listOf("C", "G", "Am", "F"), progressions[0].bars.map { it.chord.name })
        // Jazzy is all seventh chords; Pop/Emotional are triads.
        assertTrue(progressions[2].bars.all { it.chord.isSeventh && it.chord.intervals.size == 4 })
        assertTrue(progressions[0].bars.all { !it.chord.isSeventh && it.chord.intervals.size == 3 })
        // The three variations are not all the same progression.
        val displays = progressions.map { it.bars.joinToString(",") { b -> b.chord.name } }.toSet()
        assertTrue("expected distinct progressions, got $displays", displays.size >= 2)
    }

    @Test
    fun basslinesMatchChordRootsAndStylePatterns() {
        val notes = popMelody()
        val progressions = ChordProgressionGenerator.generateAll(cMajor, notes, numBars = 4)
            .map { GeneratedProgression(it, BasslineGenerator.generate(it)) }

        // Pop: 8 eighth-note roots per bar.
        val pop = progressions[0]
        assertEquals(32, pop.bassline.size)
        assertTrue(pop.bassline.all { it.durationBeats == 0.5 })
        pop.progression.bars.forEachIndexed { barIndex, bar ->
            val first = pop.bassline.first { it.startBeat == barIndex * 4.0 }
            assertEquals(bar.chord.rootPitchClass, MusicTheory.pitchClass(first.midi))
        }

        // Emotional: half-note root -> fifth (+7 semitones) per bar.
        val emo = progressions[1]
        assertEquals(8, emo.bassline.size)
        emo.bassline.chunked(2).forEach { pair ->
            assertEquals(7, pair[1].midi - pair[0].midi)
            assertEquals(2.0, pair[0].durationBeats, 0.0)
        }

        // Jazzy: 4 walking quarters per bar; approach note leads into next root.
        val jazzy = progressions[2]
        assertEquals(16, jazzy.bassline.size)
        jazzy.progression.bars.dropLast(1).forEachIndexed { barIndex, bar ->
            val barNotes = jazzy.bassline.filter { it.startBeat in (barIndex * 4.0)..(barIndex * 4.0 + 3.0) }
            assertEquals(4, barNotes.size)
            assertEquals(bar.chord.rootPitchClass, MusicTheory.pitchClass(barNotes.first().midi))
            val nextRoot = BasslineGenerator.bassRootMidi(jazzy.progression.bars[barIndex + 1].chord.rootPitchClass)
            assertEquals("approach into next bar root", nextRoot - 1, barNotes.last().midi)
        }
    }

    @Test
    fun alternativesRankingExcludesCurrent() {
        val notes = popMelody()
        val current = MusicTheory.chordForDegree(cMajor, 1, seventh = false)
        val alts = ChordProgressionGenerator.alternativesForBar(
            cMajor, ProgressionStyle.POP, notes, barIndex = 0, currentChord = current
        )
        assertEquals(6, alts.size)
        assertTrue(alts.none { it.name == current.name })
        // Best alternative for a C-major-arpeggio bar should contain C/E/G tones:
        // Am (vi) covers C+E; Em (iii) covers E+G. Either must outrank e.g. F.
        assertTrue(alts.first().name in listOf("Am", "Em"))
    }

    @Test
    fun textChartAndMidiAndCodecs() {
        val notes = popMelody()
        val prog = ChordProgressionGenerator.generate(ProgressionStyle.POP, cMajor, notes, 4)
        val generated = GeneratedProgression(prog, BasslineGenerator.generate(prog))

        val text = TextExporter.chart("Test idea", cMajor, 112.0, generated, notes)
        assertTrue(text.contains("Test idea"))
        assertTrue(text.contains("C major"))
        assertTrue(text.contains("112"))
        assertTrue(text.contains("| C | G | Am | F |"))
        assertTrue(text.contains("bar 1:"))

        val midi = MidiExporter.toBytes(notes, generated, bpm = 112.0, title = "Test idea")
        assertEquals("MThd", String(midi, 0, 4, Charsets.US_ASCII))
        val headerFormat = ((midi[8].toInt() and 0xFF) shl 8) or (midi[9].toInt() and 0xFF)
        val headerTracks = ((midi[10].toInt() and 0xFF) shl 8) or (midi[11].toInt() and 0xFF)
        val division = ((midi[12].toInt() and 0xFF) shl 8) or (midi[13].toInt() and 0xFF)
        assertEquals(1, headerFormat)
        assertEquals(4, headerTracks)
        assertEquals(480, division)
        val asText = String(midi, Charsets.ISO_8859_1)
        assertEquals(4, countOccurrences(asText, "MTrk"))
        assertTrue(midi.any { it == 0x90.toByte() }) // note-on present
        // End-of-track meta sequence FF 2F 00 present.
        assertTrue(midi.toList().windowed(3).any { it == listOf(0xFF.toByte(), 0x2F, 0x00) })

        // Codec round-trips (Room storage).
        assertEquals(notes, IdeaCodecs.decodeNotes(IdeaCodecs.encodeNotes(notes)))
        val decodedProg = IdeaCodecs.decodeProgression(IdeaCodecs.encodeProgression(prog), cMajor)
        assertEquals(prog.style, decodedProg.style)
        assertEquals(prog.bars.map { it.chord }, decodedProg.bars.map { it.chord })
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            count++; idx = found + needle.length
        }
        return count
    }
}
