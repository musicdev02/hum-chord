package com.musicdev02.humchord.data

import com.musicdev02.humchord.data.db.IdeaDao
import com.musicdev02.humchord.data.db.IdeaEntity
import com.musicdev02.humchord.model.BarChord
import com.musicdev02.humchord.model.ChordProgression
import com.musicdev02.humchord.model.ChordSpec
import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.HumIdea
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.model.ProgressionStyle
import com.musicdev02.humchord.music.BasslineGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Room <-> domain mapping plus compact string codecs (pure, testable).
 *
 * The Room DAO is synchronous (Java interface processed by javac/Room APT);
 * this repository calls it on [Dispatchers.IO] and republishes results as a
 * [Flow], so the UI gets the same reactive API a suspend/Flow DAO would give.
 */
class IdeaRepository(private val dao: IdeaDao) {

    private val _ideas = MutableStateFlow<List<HumIdea>>(emptyList())
    val ideas: Flow<List<HumIdea>> = _ideas.asStateFlow()

    suspend fun refresh() {
        val loaded = withContext(Dispatchers.IO) {
            dao.getAll().mapNotNull { entity -> runCatching { entity.toDomain() }.getOrNull() }
        }
        _ideas.value = loaded
    }

    fun observeIdeas(): Flow<List<HumIdea>> = ideas

    suspend fun save(idea: HumIdea): Long {
        val id = withContext(Dispatchers.IO) { dao.insert(idea.toEntity()) }
        refresh()
        return id
    }

    suspend fun delete(id: Long) {
        withContext(Dispatchers.IO) { dao.deleteById(id) }
        refresh()
    }
}

fun HumIdea.toEntity(): IdeaEntity = IdeaEntity().apply {
    this.id = this@toEntity.id
    title = this@toEntity.title
    createdAtEpochMs = this@toEntity.createdAtEpochMs
    keyRootPitchClass = this@toEntity.key.rootPitchClass
    keyMode = this@toEntity.key.mode.name
    bpm = this@toEntity.bpm
    notesEncoded = IdeaCodecs.encodeNotes(this@toEntity.notes)
    progressionEncoded = IdeaCodecs.encodeProgression(this@toEntity.progression.progression)
}

fun IdeaEntity.toDomain(): HumIdea {
    val key = DetectedKey(keyRootPitchClass, KeyMode.valueOf(keyMode))
    val progression = IdeaCodecs.decodeProgression(progressionEncoded, key)
    return HumIdea(
        id = id,
        title = title,
        createdAtEpochMs = createdAtEpochMs,
        notes = IdeaCodecs.decodeNotes(notesEncoded),
        key = key,
        bpm = bpm,
        progression = GeneratedProgression(progression, BasslineGenerator.generate(progression))
    )
}

object IdeaCodecs {

    // notes: "midi:startBeat:durationBeats:startSec:durationSec" joined by ","
    fun encodeNotes(notes: List<MelodyNote>): String =
        notes.joinToString(",") { "${it.midi}:${it.startBeat}:${it.durationBeats}:${it.startSec}:${it.durationSec}" }

    fun decodeNotes(encoded: String): List<MelodyNote> {
        if (encoded.isBlank()) return emptyList()
        return encoded.split(",").mapNotNull { token ->
            val p = token.split(":")
            if (p.size != 5) return@mapNotNull null
            MelodyNote(
                midi = p[0].toIntOrNull() ?: return@mapNotNull null,
                startBeat = p[1].toDoubleOrNull() ?: return@mapNotNull null,
                durationBeats = p[2].toDoubleOrNull() ?: return@mapNotNull null,
                startSec = p[3].toDoubleOrNull() ?: 0.0,
                durationSec = p[4].toDoubleOrNull() ?: 0.0
            )
        }
    }

    // progression: "STYLE|bar;bar;..." where bar = "name|rootPc|rootMidi|degree|seventh|intervals|pcs"
    fun encodeProgression(progression: ChordProgression): String {
        val bars = progression.bars.joinToString(";") { bar ->
            val c = bar.chord
            listOf(
                c.name, c.rootPitchClass.toString(), c.rootMidi.toString(),
                c.degree.toString(), c.isSeventh.toString(),
                c.intervals.joinToString("+"), c.pitchClasses.joinToString("+")
            ).joinToString("|")
        }
        return "${progression.style.name}($bars)"
    }

    fun decodeProgression(encoded: String, key: DetectedKey): ChordProgression {
        val styleToken = encoded.substringBefore("(", "")
        val style = runCatching { ProgressionStyle.valueOf(styleToken) }.getOrDefault(ProgressionStyle.POP)
        val inside = encoded.substringAfter("(", "").substringBeforeLast(")", "")
        if (inside.isBlank()) return ChordProgression(style, emptyList(), key)
        val bars = inside.split(";").mapIndexedNotNull { index, token ->
            val p = token.split("|")
            if (p.size != 7) return@mapIndexedNotNull null
            val chord = ChordSpec(
                name = p[0],
                rootPitchClass = p[1].toIntOrNull() ?: return@mapIndexedNotNull null,
                rootMidi = p[2].toIntOrNull() ?: return@mapIndexedNotNull null,
                degree = p[3].toIntOrNull() ?: 1,
                isSeventh = p[4].toBoolean(),
                intervals = p[5].split("+").mapNotNull { it.toIntOrNull() },
                pitchClasses = p[6].split("+").mapNotNull { it.toIntOrNull() }
            )
            BarChord(index, chord)
        }
        return ChordProgression(style, bars, key)
    }
}
