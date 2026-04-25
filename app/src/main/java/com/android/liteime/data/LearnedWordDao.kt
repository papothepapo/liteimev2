package com.android.liteime.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface LearnedWordDao {
    @Query("SELECT * FROM learned_words")
    suspend fun getAll(): List<LearnedWordEntity>

    @Query("UPDATE learned_words SET acceptCount = acceptCount + 1 WHERE word = :word")
    suspend fun incrementExisting(word: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: LearnedWordEntity): Long
}
