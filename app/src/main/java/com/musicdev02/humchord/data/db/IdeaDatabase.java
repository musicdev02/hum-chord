package com.musicdev02.humchord.data.db;

import androidx.room.Database;
import androidx.room.RoomDatabase;

@Database(entities = {IdeaEntity.class}, version = 1, exportSchema = false)
public abstract class IdeaDatabase extends RoomDatabase {
    public abstract IdeaDao ideaDao();
}
