package com.android.liteime.data

class EmojiRecentRepository(
    private val dao: EmojiRecentDao,
) {
    suspend fun recent(limit: Int = 30): List<String> = dao.recent(limit).map { it.emoji }

    suspend fun record(emoji: String, timestamp: Long) {
        dao.upsert(EmojiRecentEntity(emoji = emoji, lastUsedAt = timestamp))
    }
}
