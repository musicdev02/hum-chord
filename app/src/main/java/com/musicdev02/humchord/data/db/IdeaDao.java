package com.musicdev02.humchord.data.db;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

/** Synchronous DAO — IdeaRepository calls it on Dispatchers.IO and exposes Flow. */
@Dao
public interface IdeaDao {

    @Query("SELECT * FROM ideas ORDER BY createdAtEpochMs DESC")
    List<IdeaEntity> getAll();

    @Query("SELECT * FROM ideas WHERE id = :id")
    IdeaEntity getById(long id);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insert(IdeaEntity entity);

    @Query("DELETE FROM ideas WHERE id = :id")
    void deleteById(long id);
}
