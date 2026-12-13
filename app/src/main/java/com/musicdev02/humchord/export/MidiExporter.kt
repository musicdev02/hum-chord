package com.musicdev02.humchord.export

import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.ChordProgressionGenerator
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Standard MIDI File (format 1) writer with three tracks:
 * 0 = conductor (tempo/time signature), 1 = melody, 2 = chords, 3 = bass.
 * Pure Kotlin/JVM — unit-testable without Android.
 */
object MidiExporter {

    const val TICKS_PER_QUARTER = 480

    fun toBytes(
        notes: List<MelodyNote>,
        progression: GeneratedProgression,
        bpm: Double,
        title: String = "HumChord idea"
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeHeader(out)
        val songBeats = (progression.progression.bars.size * ChordProgressionGenerator.BEATS_PER_BAR)
            .coerceAtLeast(4.0)
        writeTrack(out, conductorTrack(bpm, title, songBeats))
        writeTrack(out, noteTrack(notes, channel = 0, velocity = 90, name = "Melody"))
        writeTrack(out, chordTrack(progression, channel = 1, velocity = 68))
        writeTrack(out, bassTrack(progression, channel = 2, velocity = 104))
        return out.toByteArray()
    }

    fun writeTo(
        stream: OutputStream,
        notes: List<MelodyNote>,
        progression: GeneratedProgression,
        bpm: Double,
        title: String = "HumChord idea"
    ) {
        stream.write(toBytes(notes, progression, bpm, title))
        stream.flush()
    }

    // ---- track construction (events keyed by absolute tick) ----

    private data class Event(val tick: Int, val bytes: ByteArray, val order: Int)

    private class TrackBuilder {
        private val events = mutableListOf<Event>()
        fun add(tick: Int, order: Int, vararg bytes: Int) {
            events += Event(tick.coerceAtLeast(0), ByteArray(bytes.size) { bytes[it].toByte() }, order)
        }
        fun noteOn(tick: Int, channel: Int, midi: Int, velocity: Int) =
            add(tick, 1, 0x90 or channel, midi.coerceIn(0, 127), velocity.coerceIn(1, 127))
        fun noteOff(tick: Int, channel: Int, midi: Int) =
            add(tick, 0, 0x80 or channel, midi.coerceIn(0, 127), 0)
        fun meta(tick: Int, order: Int, vararg bytes: Int) = add(tick, order, *bytes)

        fun build(endTick: Int): ByteArray {
            // Note-offs before note-ons at the same tick; stable within groups.
            val sorted = events.sortedWith(compareBy<Event> { it.tick }.thenBy { it.order })
            val out = ByteArrayOutputStream()
            var lastTick = 0
            for (event in sorted) {
                writeVlq(out, (event.tick - lastTick).coerceAtLeast(0))
                out.write(event.bytes)
                lastTick = event.tick
            }
            // End-of-track meta event.
            writeVlq(out, (endTick - lastTick).coerceAtLeast(0))
            out.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
            return out.toByteArray()
        }
    }

    private fun beatsToTicks(beats: Double): Int =
        kotlin.math.round(beats * TICKS_PER_QUARTER).toInt().coerceAtLeast(1)

    private fun conductorTrack(bpm: Double, title: String, totalBeats: Double): ByteArray {
        val track = TrackBuilder()
        // Track name meta FF03
        val nameBytes = title.toByteArray(Charsets.UTF_8)
        val nameEvent = mutableListOf(0xFF, 0x03, nameBytes.size)
        nameBytes.forEach { nameEvent += it.toInt() and 0xFF }
        track.add(0, 0, *nameEvent.toIntArray())
        // Time signature 4/4: FF58 04 04 02 18 08
        track.meta(0, 0, 0xFF, 0x58, 0x04, 0x04, 0x02, 0x18, 0x08)
        // Tempo: microseconds per quarter (clamped to a sane range)
        val micros = (60_000_000.0 / bpm.coerceIn(20.0, 400.0)).toInt().coerceIn(1, 0xFFFFFF)
        track.meta(0, 0, 0xFF, 0x51, 0x03, (micros shr 16) and 0xFF, (micros shr 8) and 0xFF, micros and 0xFF)
        return track.build(beatsToTicks(totalBeats))
    }

    private fun noteTrack(notes: List<MelodyNote>, channel: Int, velocity: Int, name: String): ByteArray {
        val track = TrackBuilder()
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val nameEvent = mutableListOf(0xFF, 0x03, nameBytes.size)
        nameBytes.forEach { nameEvent += it.toInt() and 0xFF }
        track.add(0, 0, *nameEvent.toIntArray())
        for (note in notes) {
            val start = beatsToTicks(note.startBeat)
            val end = beatsToTicks(note.endBeat).coerceAtLeast(start + 1)
            track.noteOn(start, channel, note.midi, velocity)
            track.noteOff(end, channel, note.midi)
        }
        val endBeat = notes.maxOfOrNull { it.endBeat } ?: 4.0
        return track.build(beatsToTicks(endBeat))
    }

    private fun chordTrack(progression: GeneratedProgression, channel: Int, velocity: Int): ByteArray {
        val track = TrackBuilder()
        for (bar in progression.progression.bars) {
            val startBeat = bar.barIndex * ChordProgressionGenerator.BEATS_PER_BAR
            val startTick = beatsToTicks(startBeat)
            val endTick = beatsToTicks(startBeat + ChordProgressionGenerator.BEATS_PER_BAR)
            for (interval in bar.chord.intervals) {
                val midi = (bar.chord.rootMidi + interval).coerceIn(0, 127)
                track.noteOn(startTick, channel, midi, velocity)
                track.noteOff(endTick, channel, midi)
            }
        }
        val endBeat = progression.progression.bars.size * ChordProgressionGenerator.BEATS_PER_BAR
        return track.build(beatsToTicks(endBeat.coerceAtLeast(4.0)))
    }

    private fun bassTrack(progression: GeneratedProgression, channel: Int, velocity: Int): ByteArray {
        val track = TrackBuilder()
        for (bass in progression.bassline) {
            val startTick = beatsToTicks(bass.startBeat)
            val endTick = beatsToTicks(bass.startBeat + bass.durationBeats).coerceAtLeast(startTick + 1)
            track.noteOn(startTick, channel, bass.midi, velocity)
            track.noteOff(endTick, channel, bass.midi)
        }
        val endBeat = progression.bassline.maxOfOrNull { it.startBeat + it.durationBeats } ?: 4.0
        return track.build(beatsToTicks(endBeat))
    }

    private fun writeHeader(out: ByteArrayOutputStream) {
        out.write("MThd".toByteArray(Charsets.US_ASCII))
        out.write(int32(6))
        out.write(int16(1))            // format 1
        out.write(int16(4))            // conductor + melody + chords + bass
        out.write(int16(TICKS_PER_QUARTER))
    }

    private fun writeTrack(out: ByteArrayOutputStream, data: ByteArray) {
        out.write("MTrk".toByteArray(Charsets.US_ASCII))
        out.write(int32(data.size))
        out.write(data)
    }

    private fun int16(v: Int): ByteArray =
        byteArrayOf(((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte())

    private fun int32(v: Int): ByteArray = byteArrayOf(
        ((v shr 24) and 0xFF).toByte(), ((v shr 16) and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte()
    )

    private fun writeVlq(out: ByteArrayOutputStream, value: Int) {
        var v = value.coerceAtLeast(0)
        val bytes = mutableListOf<Int>()
        bytes += v and 0x7F
        v = v ushr 7
        while (v > 0) {
            bytes += (v and 0x7F) or 0x80
            v = v ushr 7
        }
        for (i in bytes.size - 1 downTo 0) out.write(bytes[i])
    }
}
