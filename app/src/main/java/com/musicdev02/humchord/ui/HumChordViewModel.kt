package com.musicdev02.humchord.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.musicdev02.humchord.audio.AudioRecorderEngine
import com.musicdev02.humchord.audio.Metronome
import com.musicdev02.humchord.audio.PlaybackEngine
import com.musicdev02.humchord.audio.PlaybackParams
import com.musicdev02.humchord.audio.PlaybackUiState
import com.musicdev02.humchord.audio.RecordingResult
import com.musicdev02.humchord.audio.RecordingUiState
import com.musicdev02.humchord.audio.StemMix
import com.musicdev02.humchord.data.IdeaRepository
import com.musicdev02.humchord.di.AppContainer
import com.musicdev02.humchord.dsp.AnalysisResult
import com.musicdev02.humchord.dsp.BpmEstimator
import com.musicdev02.humchord.dsp.MelodyAnalysisPipeline
import com.musicdev02.humchord.dsp.PitchFrame
import com.musicdev02.humchord.export.MidiExporter
import com.musicdev02.humchord.export.TextExporter
import com.musicdev02.humchord.model.BarChord
import com.musicdev02.humchord.model.ChordSpec
import com.musicdev02.humchord.model.DetectedKey
import com.musicdev02.humchord.model.GeneratedProgression
import com.musicdev02.humchord.model.HumIdea
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.ProgressionStyle
import com.musicdev02.humchord.music.BasslineGenerator
import com.musicdev02.humchord.music.ChordProgressionGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Screen { RECORD, LIBRARY }

data class HumChordUiState(
    val screen: Screen = Screen.RECORD,
    val recording: RecordingUiState = RecordingUiState(),
    val isCountingIn: Boolean = false,
    val countInBeat: Int = -1,
    val countInEnabled: Boolean = false,
    val tapBpm: Double? = null,
    val isAnalyzing: Boolean = false,
    val analysis: AnalysisResult? = null,
    /** Effective progressions (base analysis with per-bar chord overrides applied). */
    val progressions: List<GeneratedProgression> = emptyList(),
    val selectedStyleIndex: Int = 0,
    val chordOverrides: Map<ProgressionStyle, Map<Int, ChordSpec>> = emptyMap(),
    val chordCycleIndex: Map<ProgressionStyle, Map<Int, Int>> = emptyMap(),
    val playback: PlaybackUiState = PlaybackUiState(),
    val mix: StemMix = StemMix(),
    val savedIdeas: List<HumIdea> = emptyList(),
    val ideaTitle: String = "",
    val message: String? = null
) {
    val selectedProgression: GeneratedProgression? get() = progressions.getOrNull(selectedStyleIndex)
    val key: DetectedKey? get() = analysis?.key
    val bpm: Double get() = analysis?.bpm ?: tapBpm ?: 100.0
}

class HumChordViewModel(
    private val recorder: AudioRecorderEngine,
    private val playbackEngine: PlaybackEngine,
    private val metronome: Metronome,
    private val repository: IdeaRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HumChordUiState())
    val uiState: StateFlow<HumChordUiState> = _uiState.asStateFlow()

    // Last completed take, kept in memory for re-analysis (overrides) + vocal playback.
    private var lastFrames: List<PitchFrame> = emptyList()
    private var lastVocalSamples: FloatArray? = null
    private var lastVocalStartSec: Double = 0.0
    private var countInJob: Job? = null
    private val tapTimesSec = mutableListOf<Double>()

    init {
        viewModelScope.launch { repository.refresh() }
        viewModelScope.launch { recorder.state.collect { r -> _uiState.value = _uiState.value.copy(recording = r) } }
        viewModelScope.launch { playbackEngine.state.collect { p -> _uiState.value = _uiState.value.copy(playback = p) } }
        viewModelScope.launch { playbackEngine.mix.collect { m -> _uiState.value = _uiState.value.copy(mix = m) } }
        viewModelScope.launch {
            repository.observeIdeas().collect { ideas ->
                _uiState.value = _uiState.value.copy(savedIdeas = ideas)
            }
        }
    }

    // ---------- navigation ----------

    fun showScreen(screen: Screen) {
        _uiState.value = _uiState.value.copy(screen = screen)
    }

    fun dismissMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    fun notifyMessage(text: String) {
        _uiState.value = _uiState.value.copy(message = text)
    }

    // ---------- recording ----------

    fun setCountInEnabled(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(countInEnabled = enabled)
    }

    fun onTapTempo() {
        val nowSec = SystemClock.elapsedRealtime() / 1000.0
        if (tapTimesSec.isNotEmpty() && nowSec - tapTimesSec.last() > 2.0) tapTimesSec.clear()
        tapTimesSec += nowSec
        if (tapTimesSec.size >= 2) {
            val bpm = BpmEstimator.estimateFromTaps(tapTimesSec.toList())
            _uiState.value = _uiState.value.copy(tapBpm = bpm)
        }
    }

    /** Big record button: start (with optional count-in) or stop+analyse. */
    fun onRecordButton() {
        if (recorder.isRecording) {
            finishRecording()
            return
        }
        if (countInJob?.isActive == true) {
            countInJob?.cancel()
            countInJob = null
            _uiState.value = _uiState.value.copy(isCountingIn = false, countInBeat = -1)
            return
        }
        countInJob = viewModelScope.launch {
            if (_uiState.value.countInEnabled) {
                _uiState.value = _uiState.value.copy(isCountingIn = true, countInBeat = 0)
                val bpm = _uiState.value.tapBpm ?: _uiState.value.analysis?.bpm ?: 100.0
                metronome.countIn(bpm, beats = 4) { beat ->
                    _uiState.value = _uiState.value.copy(countInBeat = beat)
                }
                _uiState.value = _uiState.value.copy(isCountingIn = false, countInBeat = -1)
            }
            try {
                playbackEngine.stop()
                recorder.start()
                _uiState.value = _uiState.value.copy(message = null)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isCountingIn = false, countInBeat = -1,
                    message = "Could not start recording: ${e.message ?: "microphone unavailable"}"
                )
            }
        }
    }

    private fun finishRecording() {
        val result = try {
            recorder.stop()
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(message = "Recording failed: ${e.message}")
            return
        }
        lastFrames = result.frames
        lastVocalSamples = result.samples
        lastVocalStartSec = result.leadingSilenceSec
        analyze(result)
    }

    private fun analyze(result: RecordingResult) {
        _uiState.value = _uiState.value.copy(isAnalyzing = true, message = null)
        viewModelScope.launch {
            val analysis = withContext(Dispatchers.Default) {
                MelodyAnalysisPipeline.analyze(result.frames)
            }
            if (analysis.notes.isEmpty()) {
                _uiState.value = _uiState.value.copy(
                    isAnalyzing = false, analysis = analysis,
                    progressions = analysis.progressions,
                    selectedStyleIndex = 0, chordOverrides = emptyMap(), chordCycleIndex = emptyMap(),
                    message = "No clear melody detected — hum a little louder/closer and try again."
                )
            } else {
                _uiState.value = _uiState.value.copy(
                    isAnalyzing = false, analysis = analysis,
                    progressions = analysis.progressions,
                    selectedStyleIndex = 0, chordOverrides = emptyMap(), chordCycleIndex = emptyMap(),
                    message = "Detected ${analysis.notes.size} notes — tap a chord card to try alternatives."
                )
            }
        }
    }

    // ---------- manual overrides (key / BPM) ----------

    fun applyKeyOverride(rootPitchClass: Int, mode: KeyMode) {
        val analysis = _uiState.value.analysis ?: return
        if (analysis.key.rootPitchClass == rootPitchClass && analysis.key.mode == mode) return
        playbackEngine.stop()
        val newKey = DetectedKey(rootPitchClass, mode, analysis.key.confidence)
        reanalyze(overrideKey = newKey, overrideBpm = analysis.bpm, clearChordOverrides = true)
    }

    fun applyBpmOverride(bpm: Double) {
        val analysis = _uiState.value.analysis ?: return
        if (kotlin.math.abs(analysis.bpm - bpm) < 0.5) return
        playbackEngine.stop()
        reanalyze(overrideKey = analysis.key, overrideBpm = bpm, clearChordOverrides = false)
    }

    private fun reanalyze(overrideKey: DetectedKey?, overrideBpm: Double?, clearChordOverrides: Boolean) {
        val current = _uiState.value
        val analysis = current.analysis ?: return
        _uiState.value = current.copy(isAnalyzing = true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                if (lastFrames.isNotEmpty()) {
                    MelodyAnalysisPipeline.analyze(lastFrames, overrideKey = overrideKey, overrideBpm = overrideBpm)
                } else {
                    MelodyAnalysisPipeline.buildResult(
                        notes = analysis.notes,
                        key = overrideKey ?: analysis.key,
                        bpm = overrideBpm ?: analysis.bpm
                    )
                }
            }
            val state = _uiState.value
            val overrides = if (clearChordOverrides) emptyMap() else state.chordOverrides
            _uiState.value = state.copy(
                isAnalyzing = false,
                analysis = result,
                chordOverrides = overrides,
                chordCycleIndex = if (clearChordOverrides) emptyMap() else state.chordCycleIndex,
                progressions = applyOverrides(result.progressions, overrides)
            )
        }
    }

    // ---------- progressions ----------

    fun selectStyle(index: Int) {
        if (index in _uiState.value.progressions.indices) {
            _uiState.value = _uiState.value.copy(selectedStyleIndex = index)
        }
    }

    /** Tap a bar card: cycle to the next-best fitting diatonic chord for that bar. */
    fun cycleChord(barIndex: Int) {
        val state = _uiState.value
        val analysis = state.analysis ?: return
        val progression = state.selectedProgression ?: return
        val style = progression.style
        val base = analysis.progressions.firstOrNull { it.style == style } ?: return
        val baseChord = base.progression.bars.getOrNull(barIndex)?.chord ?: return

        val ranked = listOf(baseChord) + ChordProgressionGenerator.alternativesForBar(
            key = analysis.key,
            style = style,
            notes = analysis.notes,
            barIndex = barIndex,
            currentChord = baseChord
        )
        val currentIndex = state.chordCycleIndex[style]?.get(barIndex) ?: 0
        val nextIndex = (currentIndex + 1) % ranked.size
        val nextChord = ranked[nextIndex]

        val newOverrides = state.chordOverrides.toMutableMap()
        val styleOverrides = (newOverrides[style] ?: emptyMap()).toMutableMap()
        if (nextIndex == 0) styleOverrides.remove(barIndex) else styleOverrides[barIndex] = nextChord
        if (styleOverrides.isEmpty()) newOverrides.remove(style) else newOverrides[style] = styleOverrides

        val newCycles = state.chordCycleIndex.toMutableMap()
        val styleCycles = (newCycles[style] ?: emptyMap()).toMutableMap()
        styleCycles[barIndex] = nextIndex
        newCycles[style] = styleCycles

        // Playback snapshot would be stale after editing — stop it for clarity.
        playbackEngine.stop()

        _uiState.value = state.copy(
            chordOverrides = newOverrides,
            chordCycleIndex = newCycles,
            progressions = applyOverrides(analysis.progressions, newOverrides),
            message = "Bar ${barIndex + 1}: ${nextChord.name}"
        )
    }

    private fun applyOverrides(
        base: List<GeneratedProgression>,
        overrides: Map<ProgressionStyle, Map<Int, ChordSpec>>
    ): List<GeneratedProgression> = base.map { generated ->
        val styleOverrides = overrides[generated.style]
        if (styleOverrides.isNullOrEmpty()) {
            generated
        } else {
            val prog = generated.progression.copy(
                bars = generated.progression.bars.map { bar ->
                    styleOverrides[bar.barIndex]?.let { BarChord(bar.barIndex, it) } ?: bar
                }
            )
            GeneratedProgression(prog, BasslineGenerator.generate(prog))
        }
    }

    // ---------- playback ----------

    fun togglePlayback() {
        val state = _uiState.value
        when {
            state.playback.isPlaying -> playbackEngine.pause()
            state.playback.isPaused -> playbackEngine.resume()
            else -> {
                val progression = state.selectedProgression ?: return
                val analysis = state.analysis ?: return
                playbackEngine.play(
                    PlaybackParams(
                        vocalSamples = lastVocalSamples,
                        vocalStartSec = lastVocalStartSec,
                        notes = analysis.notes,
                        progression = progression,
                        bpm = analysis.bpm
                    )
                )
            }
        }
    }

    fun stopPlayback() = playbackEngine.stop()

    fun setMix(mix: StemMix) = playbackEngine.setMix(mix)

    // ---------- library / save / export ----------

    fun onTitleChange(title: String) {
        _uiState.value = _uiState.value.copy(ideaTitle = title)
    }

    fun saveIdea() {
        val state = _uiState.value
        val analysis = state.analysis ?: return
        val progression = state.selectedProgression ?: return
        val title = state.ideaTitle.ifBlank {
            "Hum idea " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        }
        val idea = HumIdea(
            title = title,
            createdAtEpochMs = System.currentTimeMillis(),
            notes = analysis.notes,
            key = analysis.key,
            bpm = analysis.bpm,
            progression = progression
        )
        viewModelScope.launch {
            repository.save(idea)
            _uiState.value = _uiState.value.copy(message = "Saved “$title” to your library.")
        }
    }

    fun deleteIdea(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun loadIdea(idea: HumIdea) {
        if (recorder.isRecording) recorder.cancel()
        playbackEngine.stop()
        lastFrames = emptyList()
        lastVocalSamples = null // library ideas store no audio → melody is synthesised on playback
        lastVocalStartSec = 0.0
        val rebuilt = MelodyAnalysisPipeline.buildResult(idea.notes, idea.key, idea.bpm)
        val styleIndex = rebuilt.progressions.indexOfFirst { it.style == idea.progression.style }
            .takeIf { it >= 0 } ?: 0
        _uiState.value = _uiState.value.copy(
            screen = Screen.RECORD,
            analysis = rebuilt,
            progressions = rebuilt.progressions,
            selectedStyleIndex = styleIndex,
            chordOverrides = emptyMap(),
            chordCycleIndex = emptyMap(),
            ideaTitle = idea.title,
            message = "Loaded “${idea.title}”."
        )
    }

    fun newIdea() {
        if (recorder.isRecording) recorder.cancel()
        countInJob?.cancel()
        playbackEngine.stop()
        lastFrames = emptyList()
        lastVocalSamples = null
        lastVocalStartSec = 0.0
        _uiState.value = _uiState.value.copy(
            analysis = null, progressions = emptyList(), selectedStyleIndex = 0,
            chordOverrides = emptyMap(), chordCycleIndex = emptyMap(),
            ideaTitle = "", isCountingIn = false, countInBeat = -1, message = null
        )
    }

    fun buildTextExport(): String? {
        val state = _uiState.value
        val analysis = state.analysis ?: return null
        val progression = state.selectedProgression ?: return null
        return TextExporter.chart(
            title = state.ideaTitle.ifBlank { "HumChord idea" },
            key = analysis.key,
            bpm = analysis.bpm,
            progression = progression,
            notes = analysis.notes
        )
    }

    fun buildMidiExport(): ByteArray? {
        val state = _uiState.value
        val analysis = state.analysis ?: return null
        val progression = state.selectedProgression ?: return null
        return MidiExporter.toBytes(
            notes = analysis.notes,
            progression = progression,
            bpm = analysis.bpm,
            title = state.ideaTitle.ifBlank { "HumChord idea" }
        )
    }

    override fun onCleared() {
        countInJob?.cancel()
        recorder.release()
        playbackEngine.release()
        metronome.close()
        super.onCleared()
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(HumChordViewModel::class.java))
                    return HumChordViewModel(
                        recorder = container.recorder,
                        playbackEngine = container.playback,
                        metronome = container.metronome,
                        repository = container.repository
                    ) as T
                }
            }
    }
}
