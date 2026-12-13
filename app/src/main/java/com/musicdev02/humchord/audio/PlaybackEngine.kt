package com.musicdev02.humchord.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.ChordProgressionGenerator
import com.musicdev02.humchord.music.MusicTheory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** Independent per-stem gains/mutes (Vocals, Chords, Bass). */
data class StemMix(
    val vocalGain: Float = 0.9f,
    val chordGain: Float = 0.55f,
    val bassGain: Float = 0.8f,
    val vocalMuted: Boolean = false,
    val chordMuted: Boolean = false,
    val bassMuted: Boolean = false
) {
    val effectiveVocal: Float get() = if (vocalMuted) 0f else vocalGain
    val effectiveChords: Float get() = if (chordMuted) 0f else chordGain
    val effectiveBass: Float get() = if (bassMuted) 0f else bassGain
}

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val currentBar: Int = -1,
    val hasAudio: Boolean = false
)

data class PlaybackParams(
    /** Original hum recording (null for library ideas saved without audio → melody is synthesised). */
    val vocalSamples: FloatArray? = null,
    /** Offset of beat 0 inside [vocalSamples] (leading silence before the first sung note). */
    val vocalStartSec: Double = 0.0,
    val sampleRate: Int = AudioRecorderEngine.SAMPLE_RATE,
    val notes: List<MelodyNote>,
    val progression: GeneratedProgression,
    val bpm: Double
)

/**
 * Synchronised playback of the original vocal recording + synthesised chords +
 * bassline, mixed chunk-by-chunk onto a single [AudioTrack] stream sampled
 * against the beat grid. Stem gains/mutes ([mix]) are read per chunk, so
 * toggles apply live without restarting playback. Rendering runs on
 * [Dispatchers.Default].
 */
class PlaybackEngine(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _mix = MutableStateFlow(StemMix())
    val mix: StateFlow<StemMix> = _mix.asStateFlow()
    fun setMix(mix: StemMix) { _mix.value = mix }

    private var params: PlaybackParams? = null
    private var track: AudioTrack? = null
    private var job: Job? = null
    @Volatile private var playing = false
    @Volatile private var generation = 0
    private var positionSample: Long = 0

    val isPlaying: Boolean get() = _state.value.isPlaying

    /** Start (or restart) playback from the beginning. */
    fun play(newParams: PlaybackParams) {
        stopInternal()
        params = newParams
        positionSample = 0
        val gen = ++generation
        val duration = durationSec(newParams)
        _state.value = PlaybackUiState(isPlaying = true, durationSec = duration, currentBar = 0, hasAudio = true)
        playing = true
        val audioTrack = createTrack(newParams.sampleRate)
        track = audioTrack
        audioTrack.play()
        job = scope.launch { renderLoop(newParams, audioTrack, gen) }
    }

    /** Pause (flushes the small hardware buffer; position is preserved). */
    fun pause() {
        if (!playing) return
        playing = false
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        _state.value = _state.value.copy(isPlaying = false, isPaused = true)
    }

    /** Resume from the paused position. */
    fun resume() {
        val p = params ?: return
        if (playing) return
        if (job == null || job?.isActive != true) {
            play(p.copy()) // finished or fully stopped → restart via play (position preserved below)
            // play() resets to 0; for a finished track that is the desired behaviour.
            return
        }
        runCatching { track?.play() }
        playing = true
        _state.value = _state.value.copy(isPlaying = true, isPaused = false)
    }

    fun stop() {
        stopInternal()
        _state.value = PlaybackUiState()
    }

    private fun stopInternal() {
        generation++
        playing = false
        job?.cancel()
        job = null
        track?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        track = null
        positionSample = 0
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun durationSec(p: PlaybackParams): Double {
        val beats = p.progression.progression.bars.size * ChordProgressionGenerator.BEATS_PER_BAR
        val songSec = beats * 60.0 / p.bpm
        val vocalSec = p.vocalSamples?.let { (it.size.toDouble() / p.sampleRate) - p.vocalStartSec } ?: 0.0
        return maxOf(songSec, vocalSec, 0.1)
    }

    private fun createTrack(sampleRate: Int): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 4, sampleRate * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private suspend fun renderLoop(p: PlaybackParams, audioTrack: AudioTrack, gen: Int) {
        val sampleRate = p.sampleRate
        val totalSamples = (durationSec(p) * sampleRate).toLong()
        val chunk = ShortArray(CHUNK_SAMPLES)
        var bassIndex = 0
        var melodyIndex = 0

        while (gen == generation) {
            if (!playing) { // paused: idle without writing (non-blocking writes make this safe)
                delay(30)
                continue
            }
            if (positionSample >= totalSamples) break

            val mixSnapshot = _mix.value
            val chunkStart = positionSample
            val chunkLen = minOf(CHUNK_SAMPLES.toLong(), totalSamples - chunkStart).toInt()

            // --- render one chunk ---
            var currentBar = -1
            var chordFreqs = DoubleArray(0)
            for (i in 0 until chunkLen) {
                val sampleIndex = chunkStart + i
                val tSec = sampleIndex.toDouble() / sampleRate
                val beat = tSec * p.bpm / 60.0
                var value = 0.0

                // Vocals: original recording, or synthesised melody when no audio was saved.
                val vocalGain = mixSnapshot.effectiveVocal
                if (vocalGain > 0f) {
                    val vocal = p.vocalSamples
                    if (vocal != null) {
                        val idx = ((p.vocalStartSec + tSec) * sampleRate).toLong()
                        if (idx in vocal.indices) value += vocal[idx.toInt()] * vocalGain
                    } else {
                        while (melodyIndex < p.notes.size && p.notes[melodyIndex].endBeat <= beat) melodyIndex++
                        val note = p.notes.getOrNull(melodyIndex)
                        if (note != null && beat >= note.startBeat && beat < note.endBeat) {
                            val local = beat - note.startBeat
                            val env = noteEnvelope(local, note.durationBeats)
                            val freq = MusicTheory.midiToFreq(note.midi.toDouble())
                            value += harmonicTone(freq, tSec) * 0.5 * env * vocalGain
                        }
                    }
                }

                // Chords: bar grid, faded at bar boundaries.
                val chordGain = mixSnapshot.effectiveChords
                if (chordGain > 0f) {
                    val bar = (beat / ChordProgressionGenerator.BEATS_PER_BAR).toInt()
                    if (bar != currentBar) {
                        currentBar = bar
                        val barChord = p.progression.progression.bars.getOrNull(bar)
                        chordFreqs = barChord?.chord?.intervals?.map { interval ->
                            MusicTheory.midiToFreq((barChord.chord.rootMidi + interval).toDouble())
                        }?.toDoubleArray() ?: DoubleArray(0)
                    }
                    if (chordFreqs.isNotEmpty()) {
                        val localInBar = beat - currentBar * ChordProgressionGenerator.BEATS_PER_BAR
                        val env = barEnvelope(localInBar)
                        if (env > 0.0) {
                            var chordSum = 0.0
                            for (freq in chordFreqs) chordSum += harmonicTone(freq, tSec)
                            value += (chordSum / chordFreqs.size) * 0.35 * env * chordGain
                        }
                    }
                }

                // Bass: follow the generated bassline pointer.
                val bassGain = mixSnapshot.effectiveBass
                if (bassGain > 0f) {
                    while (bassIndex < p.progression.bassline.size &&
                        p.progression.bassline[bassIndex].startBeat + p.progression.bassline[bassIndex].durationBeats <= beat
                    ) bassIndex++
                    val bass = p.progression.bassline.getOrNull(bassIndex)
                    if (bass != null && beat >= bass.startBeat && beat < bass.startBeat + bass.durationBeats) {
                        val local = beat - bass.startBeat
                        val env = bassEnvelope(local, bass.durationBeats)
                        val freq = MusicTheory.midiToFreq(bass.midi.toDouble())
                        value += harmonicTone(freq, tSec) * 0.7 * env * bassGain
                    }
                }

                chunk[i] = (value.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
            }

            // --- write chunk (non-blocking; abort cleanly if paused/stopped mid-chunk) ---
            var offset = 0
            var aborted = false
            while (offset < chunkLen) {
                if (gen != generation || !playing) { aborted = true; break }
                val written = audioTrack.write(chunk, offset, chunkLen - offset, AudioTrack.WRITE_NON_BLOCKING)
                if (written > 0) {
                    offset += written
                } else {
                    delay(5)
                }
            }
            if (aborted) {
                if (gen != generation) return
                continue // paused mid-chunk: positionSample unchanged, chunk re-rendered on resume
            }

            positionSample += chunkLen
            val positionSec = positionSample.toDouble() / sampleRate
            val beatNow = positionSec * p.bpm / 60.0
            _state.value = _state.value.copy(
                isPlaying = playing,
                positionSec = positionSec,
                currentBar = (beatNow / ChordProgressionGenerator.BEATS_PER_BAR).toInt()
                    .coerceIn(-1, p.progression.progression.bars.lastIndex)
            )
        }

        if (gen == generation) {
            // Natural completion.
            playing = false
            job = null
            _state.value = _state.value.copy(isPlaying = false, isPaused = false, positionSec = durationSec(p))
        }
    }

    companion object {
        const val CHUNK_SAMPLES = 4096

        /** Sine + light harmonics — a soft synth timbre for chords/bass/melody. */
        fun harmonicTone(freqHz: Double, tSec: Double): Double {
            val w = 2.0 * PI * freqHz * tSec
            return sin(w) + 0.35 * sin(2 * w) + 0.12 * sin(3 * w)
        }

        /** Fade in/out across a chord bar to avoid clicks at boundaries. */
        fun barEnvelope(localBeatInBar: Double): Double {
            val beatsPerBar = ChordProgressionGenerator.BEATS_PER_BAR
            val fadeIn = (localBeatInBar / 0.08).coerceIn(0.0, 1.0)
            val fadeOut = ((beatsPerBar - localBeatInBar) / 0.15).coerceIn(0.0, 1.0)
            return minOf(fadeIn, fadeOut)
        }

        fun bassEnvelope(localBeat: Double, durationBeats: Double): Double {
            val attack = (localBeat / 0.03).coerceIn(0.0, 1.0)
            val decay = 1.0 - 0.35 * (localBeat / durationBeats.coerceAtLeast(0.1))
            return attack * decay.coerceIn(0.4, 1.0)
        }

        fun noteEnvelope(localBeat: Double, durationBeats: Double): Double {
            val attack = (localBeat / 0.04).coerceIn(0.0, 1.0)
            val releaseStart = durationBeats * 0.85
            val release = if (localBeat <= releaseStart) 1.0
            else ((durationBeats - localBeat) / (durationBeats - releaseStart).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
            return minOf(attack, release)
        }
    }
}
