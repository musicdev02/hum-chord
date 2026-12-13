package com.musicdev02.humchord.data.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

/**
 * One saved idea. Melody notes and the progression are stored as compact
 * encoded strings (see IdeaCodecs in IdeaRepository.kt) to keep the schema
 * flat and the encoding trivially unit-testable.
 *
 * <p>Room entities/DAOs are declared in Java and processed with Room's
 * javac annotation processor (see app/build.gradle.kts) — this avoids the
 * KSP/Kotlin-metadata resolution issues that Room 2.7's KMP api-jar
 * triggers with KSP in this toolchain &lt;=&gt; the Kotlin code uses them as
 * plain Java classes with public fields.
 */
@Entity(tableName = "ideas")
public class IdeaEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    public String title;
    public long createdAtEpochMs;
    public int keyRootPitchClass;
    public String keyMode;
    public double bpm;
    public String notesEncoded;
    public String progressionEncoded;

    public IdeaEntity() {
    }
}
