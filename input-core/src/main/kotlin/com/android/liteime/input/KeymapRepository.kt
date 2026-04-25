package com.android.liteime.input

import kotlinx.coroutines.flow.Flow

interface KeymapRepository {
    suspend fun getFactoryKeymap(): KeymapProfile

    suspend fun getActiveKeymap(): KeymapProfile

    fun activeKeymapFlow(): Flow<KeymapProfile>

    suspend fun saveActiveKeymap(profile: KeymapProfile)
}
