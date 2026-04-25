package com.android.liteime.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface EmojiRecentDao {
    @Query("SELECT * FROM emoji_recent ORDER BY lastUsedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<EmojiRecentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EmojiRecentEntity)
}

