package com.android.liteime.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        LearnedWordEntity::class,
        EmojiRecentEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class LiteImeDatabase : RoomDatabase() {
    abstract fun learnedWordDao(): LearnedWordDao

    abstract fun emojiRecentDao(): EmojiRecentDao
}
