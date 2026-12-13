package com.musicdev02.humchord.di

import android.content.Context
import androidx.room.Room
import com.musicdev02.humchord.audio.AudioRecorderEngine
import com.musicdev02.humchord.audio.Metronome
import com.musicdev02.humchord.audio.PlaybackEngine
import com.musicdev02.humchord.data.IdeaRepository
import com.musicdev02.humchord.data.db.IdeaDatabase

/** Manual dependency injection — deliberately simple, no Hilt at MVP size. */
class AppContainer(context: Context) {
    private val database: IdeaDatabase = databaseInstance(context)
    val repository: IdeaRepository = IdeaRepository(database.ideaDao())
    val recorder: AudioRecorderEngine = AudioRecorderEngine.create()
    val playback: PlaybackEngine = PlaybackEngine()
    val metronome: Metronome = Metronome()

    companion object {
        @Volatile private var instance: IdeaDatabase? = null

        private fun databaseInstance(context: Context): IdeaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    IdeaDatabase::class.java,
                    "humchord.db"
                ).build().also { instance = it }
            }
    }
}
