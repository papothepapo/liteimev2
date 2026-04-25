package com.android.liteime.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "emoji_recent")
data class EmojiRecentEntity(
    @PrimaryKey val emoji: String,
    val lastUsedAt: Long,
)

