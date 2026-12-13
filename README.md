# HumChord — Hum-to-Chord Progression Helper

Offline-first Android app (Kotlin + Jetpack Compose, Material 3) for songwriters:
hum or sing a melody into your phone and immediately get the musical key, BPM,
3 matching chord-progression variations, and a simple bassline — then play it
back, tweak chords bar by bar, save ideas to a local library, and export a
chord chart (`.txt`) or MIDI (`.mid`). **No account, no network required.**

## Project structure

```
app/src/main/java/com/musicdev02/humchord/
├── MainActivity.kt                  # App entry, RECORD permission gate
├── di/AppContainer.kt               # Manual DI (no Hilt needed at this size)
├── ui/
│   ├── HumChordApp.kt               # Root navigation (Record ⇄ Library)
│   ├── theme/Theme.kt               # Dark-mode-first Material 3 theme ("studio" look)
│   ├── record/RecordScreen.kt       # Record screen, waveform, chord cards, playback
│   ├── library/LibraryScreen.kt     # Saved ideas list
│   └── HumChordViewModel.kt         # MVVM state (StateFlow), all user actions
├── audio/
│   ├── AudioRecorderEngine.kt       # AudioRecord 44.1kHz/16-bit PCM/mono, live peaks+pitch
│   ├── PlaybackEngine.kt            # Synced vocal+chords+bass mix, per-stem gain/mute
│   └── Metronome.kt                 # Count-in clicks + tap-tempo math
├── dsp/                             # Pure Kotlin (JVM-unit-testable, no Android deps)
│   ├── PitchDetector.kt             # YIN monophonic pitch detector (parabolic interp.)
│   ├── NoteQuantizer.kt             # Pitch frames -> quantized MIDI notes (beats)
│   ├── KeyFinder.kt                 # Krumhansl–Schmuckler key/profile correlation
│   ├── BpmEstimator.kt              # BPM from note onsets (folded to 60–170)
│   └── MelodyAnalysisPipeline.kt    # frames -> notes -> BPM -> key -> chords/bass
├── music/
│   ├── MusicTheory.kt               # Pitch classes, scales, diatonic chord building
│   ├── ChordProgressionGenerator.kt # Pop / Emotional / Jazzy variations, per-bar scoring,
│   │                                # ranked alternatives for tap-to-cycle
│   └── BasslineGenerator.kt         # Root-based rhythmic bassline per progression
├── export/
│   ├── MidiExporter.kt              # SMF format-1 writer: melody + chords + bass tracks
│   └── TextExporter.kt              # Plain-text chord chart
└── data/
    ├── db/IdeaEntity.java           # Room entity/DAO/database (Java + Room APT — see below)
    ├── db/IdeaDao.java
    ├── db/IdeaDatabase.java
    ├── IdeaRepository.kt            # Synchronous DAO on Dispatchers.IO, republished as Flow; codecs
    └── model/Models.kt              # Domain models (notes, chords, progressions)
```

## DSP / music-theory pipeline

```
AudioRecord (44.1 kHz, PCM16, mono)
  │  chunks of 2048 samples -> RMS peaks (live waveform) + live YIN pitch (stability meter)
  ▼
YIN pitch frames (freq, confidence, RMS, timestamp)     [Dispatchers.Default]
  │  voiced if confidence > 0.80 and RMS > threshold; median smoothing
  ▼
NoteQuantizer: merge same-pitch runs, drop < 90 ms blips, quantize start/duration
  │  to the nearest 1/8 note at the estimated BPM (min 1/8)
  ▼
BpmEstimator: inter-onset intervals of notes -> median, folded into 60–170 BPM
KeyFinder: duration-weighted pitch-class histogram correlated (Pearson) against
  │  all 24 Krumhansl–Schmuckler profiles (12 major + 12 minor)
  ▼
ChordProgressionGenerator (rule-based, diatonic):
  • Pop       – triads,  I–V–vi–IV style templates, chord = best melody-fit among template degrees
  • Emotional – minor-leaning templates (i–VI–III–VII / relative-major cycling)
  • Jazzy     – ii–V–I-style templates with 7th chords (maj7/min7/dom7)
  Per bar, diatonic chord candidates are scored by how many melody chord-tones they cover.
BasslineGenerator: root pattern per chord/style (Pop: 8th roots · Emotional: half-note
  root–fifth · Jazzy: walking quarters root–3rd–5th–approach)
  ▼
PlaybackEngine: chunk-wise mix of (a) original vocal PCM (b) sine/triangle chord synth
  (c) bass synth, sample-synced to the beat grid; independent gain/mute per stem.
  ▼
Room save (title, timestamp, key, BPM, notes, progression, bassline) + .txt / .mid export
```

Any detection result can be overridden in the UI (key root/mode chips, BPM slider);
chord/bass generation re-runs instantly with the overridden values.

## Build & test

Requires JDK 17+ and Android SDK platform 35.

```bash
./gradlew testDebugUnitTest   # JVM unit tests for DSP + music theory + MIDI export
./gradlew assembleDebug       # APK at app/build/outputs/apk/debug/app-debug.apk
```

> **Room note:** entities/DAO/database are Java sources processed by Room's
> javac annotation processor (`annotationProcessor`), with the repository
> calling the synchronous DAO on `Dispatchers.IO`. This was necessary because
> KSP (1 and 2) cannot resolve Room 2.7's KMP api-jar types in this setup
> (`[MissingType] … references a type that is not present`).
>
> **Container build note:** in containers whose cgroup setup makes the JDK
> print an `os,container` warning on startup, AGP's `jmod` JDK-image step can
> fail with a garbled `--module-version`. Workaround:
> `JAVA_TOOL_OPTIONS="-Xlog:os+container=off" ./gradlew …` (restart the
> Gradle daemon first with `./gradlew stop`).

## Status (MVP)

- [x] Audio capture (AudioRecord, live waveform + pitch stability, optional count-in/tap tempo)
- [x] YIN pitch detection → quantized MIDI notes; K-S key finding; onset BPM; manual overrides
- [x] 3 rule-based progression variations + generated basslines; tap-bar-to-cycle alternatives
- [x] Synced playback of vocals + synthesized chords/bass with per-stem mute/volume
- [x] Room idea library; plain-text and MIDI export; unit tests for the pure-Kotlin core
- [x] Verified in container: `./gradlew testDebugUnitTest assembleDebug` → BUILD SUCCESSFUL
      (16 JVM tests, 0 failures; debug APK ~16 MB)
- [ ] On-device listening test on a real phone (mic behaviour varies by device)
