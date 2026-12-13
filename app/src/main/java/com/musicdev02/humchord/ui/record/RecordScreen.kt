package com.musicdev02.humchord.ui.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.musicdev02.humchord.model.KeyMode
import com.musicdev02.humchord.model.MelodyNote
import com.musicdev02.humchord.music.ChordProgressionGenerator
import com.musicdev02.humchord.music.MusicTheory
import com.musicdev02.humchord.ui.HumChordUiState
import com.musicdev02.humchord.ui.HumChordViewModel
import kotlin.math.roundToInt

private fun Context.hasMicPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(viewModel: HumChordViewModel, state: HumChordUiState) {
    val context = LocalContext.current
    var micGranted by remember { mutableStateOf(context.hasMicPermission()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        if (granted) viewModel.onRecordButton()
        else viewModel.notifyMessage("Microphone permission denied — HumChord needs the mic to hear you hum.")
    }

    // Export launchers write the VM-built bytes/text to a user-picked document.
    val textExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val text = viewModel.buildTextExport()
            val ok = runCatching {
                if (text == null) error("Nothing to export")
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ?: error("Could not open file")
            }.isSuccess
            viewModel.notifyMessage(if (ok) "Chord chart exported." else "Export failed.")
        }
    }
    val midiExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/midi")
    ) { uri ->
        if (uri != null) {
            val bytes = viewModel.buildMidiExport()
            val ok = runCatching {
                if (bytes == null) error("Nothing to export")
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("Could not open file")
            }.isSuccess
            viewModel.notifyMessage(if (ok) "MIDI exported (melody + chords + bass tracks)." else "Export failed.")
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        WaveformCard(state = state)

        // Pitch stability + live note (while recording).
        if (state.recording.isRecording) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Pitch stability", style = MaterialTheme.typography.labelLarge)
                LinearProgressIndicator(
                    progress = { state.recording.pitchStability.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f)
                )
                Text("${(state.recording.pitchStability * 100).roundToInt()}%")
                state.recording.liveMidi?.let { midi ->
                    Text(
                        "♪ ${MusicTheory.midiName(midi.roundToInt())}",
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Count-in + tap tempo row.
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Count-in", style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.tapBpm?.let { "Tap tempo: ${it.roundToInt()} BPM" } ?: "4 clicks before recording",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { viewModel.onTapTempo() }) { Text("Tap") }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = state.countInEnabled, onCheckedChange = { viewModel.setCountInEnabled(it) })
                }
            }
        }

        // Big record button (+ count-in beat display).
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Box(contentAlignment = Alignment.Center) {
                Button(
                    onClick = {
                        when {
                            state.recording.isRecording || state.isCountingIn -> viewModel.onRecordButton()
                            else -> {
                                micGranted = context.hasMicPermission()
                                if (micGranted) viewModel.onRecordButton()
                                else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.size(96.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.recording.isRecording) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        if (state.recording.isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = if (state.recording.isRecording) "Stop recording" else "Start recording",
                        modifier = Modifier.size(40.dp)
                    )
                }
                if (state.isCountingIn) {
                    Text(
                        "${state.countInBeat + 1}",
                        fontSize = 44.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    state.isCountingIn -> "Count-in… tap record to cancel"
                    state.recording.isRecording -> "Recording ${"%.1f".format(state.recording.elapsedSec)}s — tap to stop & analyse"
                    state.isAnalyzing -> "Analysing pitch…"
                    else -> "Tap and hum or sing a melody"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.isAnalyzing) {
                Spacer(Modifier.height(6.dp))
                CircularProgressIndicator()
            }
        }

        val analysis = state.analysis
        if (analysis != null) {
            // Detected key/BPM summary + manual overrides.
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Detected key", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(MusicTheory.keyName(analysis.key), style = MaterialTheme.typography.titleLarge)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("BPM", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${analysis.bpm.roundToInt()}", style = MaterialTheme.typography.titleLarge)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Confidence", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${(analysis.key.confidence * 100).roundToInt()}%", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    Text(
                        "${analysis.notes.size} notes · ${state.progressions.firstOrNull()?.progression?.bars?.size ?: 0} bars",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text("Override key", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items((0..11).toList()) { pc ->
                            FilterChip(
                                selected = analysis.key.rootPitchClass == pc,
                                onClick = { viewModel.applyKeyOverride(pc, analysis.key.mode) },
                                label = { Text(MusicTheory.displayName(pc)) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = analysis.key.mode == KeyMode.MAJOR,
                            onClick = { viewModel.applyKeyOverride(analysis.key.rootPitchClass, KeyMode.MAJOR) },
                            label = { Text("Major") }
                        )
                        FilterChip(
                            selected = analysis.key.mode == KeyMode.MINOR,
                            onClick = { viewModel.applyKeyOverride(analysis.key.rootPitchClass, KeyMode.MINOR) },
                            label = { Text("Minor") }
                        )
                    }

                    var sliderBpm by remember(analysis.bpm) {
                        mutableFloatStateOf(analysis.bpm.toFloat().coerceIn(60f, 170f))
                    }
                    Text("Override BPM: ${sliderBpm.roundToInt()}", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = sliderBpm,
                        onValueChange = { sliderBpm = it },
                        onValueChangeFinished = { viewModel.applyBpmOverride(sliderBpm.toDouble()) },
                        valueRange = 60f..170f
                    )
                }
            }

            // Progression style tabs.
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.progressions.indices.toList()) { index ->
                    val prog = state.progressions[index]
                    FilterChip(
                        selected = state.selectedStyleIndex == index,
                        onClick = { viewModel.selectStyle(index) },
                        label = { Text(prog.style.displayName) },
                        leadingIcon = { Icon(Icons.Filled.MusicNote, contentDescription = null) }
                    )
                }
            }

            val selected = state.selectedProgression
            if (selected != null) {
                Text(
                    "Tap a bar to cycle its chord · now playing bar: " +
                        (if (state.playback.currentBar >= 0) "${state.playback.currentBar + 1}" else "—"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Chord cards.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(selected.progression.bars) { barChord ->
                        val barStart = barChord.barIndex * ChordProgressionGenerator.BEATS_PER_BAR
                        val bassRoot = selected.bassline
                            .filter { it.startBeat >= barStart && it.startBeat < barStart + ChordProgressionGenerator.BEATS_PER_BAR }
                            .minByOrNull { it.startBeat }
                        val isCurrentBar = state.playback.currentBar == barChord.barIndex && (state.playback.isPlaying || state.playback.isPaused)
                        Card(
                            onClick = { viewModel.cycleChord(barChord.barIndex) },
                            border = BorderStroke(
                                if (isCurrentBar) 2.dp else 1.dp,
                                if (isCurrentBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            ),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isCurrentBar) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.width(116.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Bar ${barChord.barIndex + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(barChord.chord.name, style = MaterialTheme.typography.titleLarge, fontSize = 24.sp)
                                Text(
                                    "bass ${bassRoot?.let { MusicTheory.midiName(it.midi) } ?: "—"}",
                                    color = MaterialTheme.colorScheme.secondary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
                // Bassline, written out per bar.
                Text(
                    selected.progression.bars.joinToString("\n") { barChord ->
                        val barStart = barChord.barIndex * ChordProgressionGenerator.BEATS_PER_BAR
                        val names = selected.bassline
                            .filter { it.startBeat >= barStart && it.startBeat < barStart + ChordProgressionGenerator.BEATS_PER_BAR }
                            .joinToString(" ") { MusicTheory.midiName(it.midi) }
                        "Bar ${barChord.barIndex + 1} bass: $names"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            PlaybackCard(viewModel = viewModel, state = state)

            // Save + export.
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.ideaTitle,
                        onValueChange = { viewModel.onTitleChange(it) },
                        label = { Text("Idea title") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.saveIdea() }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Save, contentDescription = null)
                            Spacer(Modifier.width(6.dp)); Text("Save")
                        }
                        OutlinedButton(onClick = { viewModel.newIdea() }) { Text("New") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { textExportLauncher.launch("humchord-${state.selectedProgression?.style?.name?.lowercase() ?: "idea"}.txt") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Text chart")
                        }
                        OutlinedButton(
                            onClick = { midiExportLauncher.launch("humchord-${state.selectedProgression?.style?.name?.lowercase() ?: "idea"}.mid") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("MIDI")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(90.dp)) // room for the bottom message bar
    }
}

@Composable
private fun WaveformCard(state: HumChordUiState) {
    val accent = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Box(modifier = Modifier.fillMaxWidth().height(150.dp).padding(12.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val midY = h / 2f
                drawLine(Color(0xFF2E374B), Offset(0f, midY), Offset(w, midY), strokeWidth = 2f)
                val notes = state.analysis?.notes.orEmpty()
                when {
                    state.recording.waveform.isNotEmpty() -> {
                        val peaks = state.recording.waveform
                        val barWidth = w / peaks.size.coerceAtLeast(1)
                        peaks.forEachIndexed { i, peak ->
                            val barH = (peak * h * 0.45f).coerceAtLeast(2f)
                            val x = i * barWidth
                            drawRect(
                                color = accent,
                                topLeft = Offset(x, midY - barH),
                                size = Size(barWidth * 0.7f, barH * 2)
                            )
                        }
                    }
                    notes.isNotEmpty() -> {
                        // Melody piano-roll: x = beat, y = pitch.
                        val totalBeats = (notes.maxOf { it.endBeat }).coerceAtLeast(4.0)
                        val minMidi = notes.minOf { it.midi } - 2
                        val maxMidi = notes.maxOf { it.midi } + 2
                        val range = (maxMidi - minMidi).coerceAtLeast(1)
                        for (note in notes) {
                            val x = (note.startBeat / totalBeats * w).toFloat()
                            val noteW = (note.durationBeats / totalBeats * w).toFloat().coerceAtLeast(6f)
                            val y = h - ((note.midi - minMidi).toFloat() / range * h)
                            drawRect(
                                color = secondary,
                                topLeft = Offset(x, y - 8f),
                                size = Size(noteW - 3f, 16f)
                            )
                        }
                        // Bar grid lines every 4 beats.
                        var beat = ChordProgressionGenerator.BEATS_PER_BAR
                        while (beat < totalBeats) {
                            val x = (beat / totalBeats * w).toFloat()
                            drawLine(Color(0xFF2E374B), Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
                            beat += ChordProgressionGenerator.BEATS_PER_BAR
                        }
                    }
                    else -> {
                        // Idle flat-line with a mic glyph hint drawn as a circle.
                        drawCircle(color = accent.copy(alpha = 0.35f), radius = 26f, center = center, style = Stroke(width = 3f))
                        drawCircle(color = accent.copy(alpha = 0.7f), radius = 5f, center = center)
                    }
                }
            }
            if (state.recording.waveform.isEmpty() && state.analysis == null) {
                Text(
                    "Hum or sing — your melody appears here",
                    modifier = Modifier.align(Alignment.BottomStart),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun PlaybackCard(viewModel: HumChordViewModel, state: HumChordUiState) {
    val playback = state.playback
    val mix = state.mix
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { viewModel.togglePlayback() }) {
                    Icon(
                        if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playback.isPlaying) "Pause" else "Play"
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (playback.isPlaying) "Pause" else if (playback.isPaused) "Resume" else "Play")
                }
                OutlinedButton(onClick = { viewModel.stopPlayback() }, enabled = playback.isPlaying || playback.isPaused) {
                    Icon(Icons.Filled.Stop, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Stop")
                }
                Text(
                    "${"%.1f".format(playback.positionSec)} / ${"%.1f".format(playback.durationSec)}s",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (playback.durationSec > 0) {
                LinearProgressIndicator(
                    progress = { (playback.positionSec / playback.durationSec).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            StemRow(
                label = "Vocals",
                gain = mix.vocalGain, muted = mix.vocalMuted,
                onGain = { viewModel.setMix(mix.copy(vocalGain = it)) },
                onMuted = { viewModel.setMix(mix.copy(vocalMuted = it)) }
            )
            StemRow(
                label = "Chords",
                gain = mix.chordGain, muted = mix.chordMuted,
                onGain = { viewModel.setMix(mix.copy(chordGain = it)) },
                onMuted = { viewModel.setMix(mix.copy(chordMuted = it)) }
            )
            StemRow(
                label = "Bass",
                gain = mix.bassGain, muted = mix.bassMuted,
                onGain = { viewModel.setMix(mix.copy(bassGain = it)) },
                onMuted = { viewModel.setMix(mix.copy(bassMuted = it)) }
            )
        }
    }
}

@Composable
private fun StemRow(
    label: String,
    gain: Float,
    muted: Boolean,
    onGain: (Float) -> Unit,
    onMuted: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMuted(!muted) }) {
            Icon(
                if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = if (muted) "Unmute $label" else "Mute $label",
                tint = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
            )
        }
        Text(label, modifier = Modifier.width(64.dp), style = MaterialTheme.typography.labelLarge)
        Slider(
            value = gain,
            onValueChange = onGain,
            enabled = !muted,
            modifier = Modifier.weight(1f),
            valueRange = 0f..1f
        )
        Text("${(gain * 100).roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun notesRange(notes: List<MelodyNote>): Pair<Int, Int> =
    (notes.minOfOrNull { it.midi } ?: 60) to (notes.maxOfOrNull { it.midi } ?: 72)
