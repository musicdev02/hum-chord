package com.musicdev02.humchord.audio

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.delay

/** Audible count-in clicks before recording (optional, 4 beats default). */
class Metronome : AutoCloseable {

    private var toneGenerator: ToneGenerator? = null

    private fun tone(): ToneGenerator =
        toneGenerator ?: ToneGenerator(AudioManager.STREAM_MUSIC, 100).also { toneGenerator = it }

    /** Run [beats] clicks at [bpm], invoking [onBeat] (0-based) just before each click. */
    suspend fun countIn(bpm: Double, beats: Int = 4, onBeat: (Int) -> Unit = {}) {
        val intervalMs = (60_000.0 / bpm.coerceIn(40.0, 240.0)).toLong()
        repeat(beats) { beat ->
            onBeat(beat)
            runCatching {
                tone().startTone(
                    if (beat == 0) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP,
                    90
                )
            }
            delay(intervalMs)
        }
    }

    fun click(accent: Boolean = false) {
        runCatching {
            tone().startTone(
                if (accent) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP,
                80
            )
        }
    }

    override fun close() {
        toneGenerator?.release()
        toneGenerator = null
    }
}
