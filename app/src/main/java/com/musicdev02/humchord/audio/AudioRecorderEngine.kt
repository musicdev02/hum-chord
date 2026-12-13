package com.musicdev02.humchord.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.musicdev02.humchord.dsp.PitchDetector
import com.musicdev02.humchord.dsp.PitchFrame
import com.musicdev02.humchord.dsp.YinPitchDetector
import com.musicdev02.humchord.music.MusicTheory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class RecordingUiState(
    val isRecording: Boolean = false,
    val elapsedSec: Double = 0.0,
    /** Rolling chunk-peak amplitudes (0..1) for the live waveform. */
    val waveform: List<Float> = emptyList(),
    /** Live fractional MIDI pitch, null when unvoiced/silent. */
    val liveMidi: Double? = null,
    val liveFreqHz: Double = 0.0,
    /** 0..1: how stable/reliable the live pitch is (confidence × pitch steadiness). */
    val pitchStability: Double = 0.0
)

data class RecordingResult(
    /** Full mono PCM recording, normalised to -1f..1f. */
    val samples: FloatArray,
    val frames: List<PitchFrame>,
    val durationSec: Double,
    /** Seconds from recording start to the first voiced frame (leading silence). */
    val leadingSilenceSec: Double
)

/**
 * Microphone capture: [AudioRecord], 44.1 kHz, 16-bit PCM, mono.
 * Runs YIN pitch detection per 2048-sample chunk (on [Dispatchers.Default])
 * and publishes live waveform peaks + pitch stability for the UI.
 * Caller must hold RECORD_AUDIO permission before calling [start].
 */
class AudioRecorderEngine(
    private val pitchDetector: PitchDetector = YinPitchDetector(SAMPLE_RATE),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val _state = MutableStateFlow(RecordingUiState())
    val state: StateFlow<RecordingUiState> = _state.asStateFlow()

    private var record: AudioRecord? = null
    private var job: Job? = null
    private val samples = mutableListOf<Float>()
    private val frames = mutableListOf<PitchFrame>()
    private val recentVoicedMidi = ArrayDeque<Double>()

    val isRecording: Boolean get() = _state.value.isRecording

    @SuppressLint("MissingPermission") // permission checked by the UI layer before start()
    fun start() {
        check(!isRecording) { "Already recording" }
        samples.clear()
        frames.clear()
        recentVoicedMidi.clear()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBuffer, CHUNK_SAMPLES * 4)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )
        require(recorder.state == AudioRecord.STATE_INITIALIZED) {
            "AudioRecord failed to initialise (state=${recorder.state})"
        }
        record = recorder
        _state.value = RecordingUiState(isRecording = true)
        recorder.startRecording()

        job = scope.launch {
            val shortBuffer = ShortArray(CHUNK_SAMPLES)
            var sampleCount = 0L
            while (isActive) {
                val read = recorder.read(shortBuffer, 0, CHUNK_SAMPLES)
                if (read <= 0) continue
                val floatChunk = FloatArray(read)
                var peak = 0f
                for (i in 0 until read) {
                    val v = shortBuffer[i] / 32768f
                    floatChunk[i] = v
                    if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
                    samples += v
                }
                sampleCount += read
                val timestampSec = (sampleCount - read).toDouble() / SAMPLE_RATE

                // Live pitch on this chunk (YIN works on ~46 ms windows).
                val result = pitchDetector.detect(floatChunk)
                val midi = if (result.isVoiced) MusicTheory.freqToMidi(result.frequencyHz) else 0.0
                val frame = PitchFrame(timestampSec, result.frequencyHz, result.confidence, result.rms, midi)
                synchronized(frames) { frames += frame }

                if (result.isVoiced) {
                    recentVoicedMidi += midi
                    while (recentVoicedMidi.size > 10) recentVoicedMidi.removeFirst()
                } else {
                    recentVoicedMidi.clear()
                }
                val stability = pitchStability(recentVoicedMidi.toList(), result.confidence)

                _state.value = RecordingUiState(
                    isRecording = true,
                    elapsedSec = sampleCount.toDouble() / SAMPLE_RATE,
                    waveform = (_state.value.waveform + peak).takeLast(MAX_WAVEFORM_PEAKS),
                    liveMidi = if (result.isVoiced) midi else null,
                    liveFreqHz = result.frequencyHz,
                    pitchStability = stability
                )
            }
        }
    }

    /** Stop and return the captured audio + pitch frames. */
    fun stop(): RecordingResult {
        val recorder = record ?: return RecordingResult(FloatArray(0), emptyList(), 0.0, 0.0)
        job?.cancel()
        job = null
        runCatching { recorder.stop() }
        runCatching { recorder.release() }
        record = null
        _state.value = _state.value.copy(isRecording = false, liveMidi = null, liveFreqHz = 0.0, pitchStability = 0.0)

        val framesCopy = synchronized(frames) { frames.toList() }
        val leading = framesCopy.firstOrNull { it.isVoiced }?.timestampSec ?: 0.0
        return RecordingResult(
            samples = samples.toFloatArray(),
            frames = framesCopy,
            durationSec = samples.size.toDouble() / SAMPLE_RATE,
            leadingSilenceSec = leading
        )
    }

    fun cancel() {
        val recorder = record
        job?.cancel()
        job = null
        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        record = null
        samples.clear()
        synchronized(frames) { frames.clear() }
        _state.value = RecordingUiState()
    }

    fun release() {
        cancel()
        scope.cancel()
    }

    private fun pitchStability(recentMidi: List<Double>, confidence: Double): Double {
        if (recentMidi.size < 2) return if (recentMidi.size == 1) confidence * 0.5 else 0.0
        val mean = recentMidi.average()
        val variance = recentMidi.sumOf { (it - mean) * (it - mean) } / recentMidi.size
        val std = kotlin.math.sqrt(variance)
        // Semitone steadiness of 0 -> factor 1; 1 semitone std -> ~0.5.
        val steadiness = 1.0 / (1.0 + std)
        return (confidence * steadiness).coerceIn(0.0, 1.0)
    }

    companion object {
        const val SAMPLE_RATE = 44100
        const val CHUNK_SAMPLES = 2048
        const val MAX_WAVEFORM_PEAKS = 160
        const val MAX_DURATION_SEC = 90

        /** Factory so the detector is created with the right sample rate. */
        fun create(): AudioRecorderEngine = AudioRecorderEngine(YinPitchDetector(SAMPLE_RATE))
    }
}
