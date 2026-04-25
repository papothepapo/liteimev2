package com.android.liteime.data

import com.android.liteime.input.DefaultKeymaps
import com.android.liteime.input.KeymapProfile
import com.android.liteime.input.KeymapRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PreferencesKeymapRepository(
    private val settingsRepository: SettingsRepository,
) : KeymapRepository {
    override suspend fun getFactoryKeymap(): KeymapProfile = DefaultKeymaps.factoryDefault()

    override suspend fun getActiveKeymap(): KeymapProfile {
        val raw = settingsRepository.getSerializedKeymap().orEmpty()
        return raw.takeIf { it.isNotBlank() }?.let(KeymapProfileCodec::deserialize) ?: DefaultKeymaps.factoryDefault()
    }

    override fun activeKeymapFlow(): Flow<KeymapProfile> =
        settingsRepository.serializedKeymapFlow().map { raw ->
            raw.orEmpty().takeIf { it.isNotBlank() }?.let(KeymapProfileCodec::deserialize)
                ?: DefaultKeymaps.factoryDefault()
        }

    override suspend fun saveActiveKeymap(profile: KeymapProfile) {
        settingsRepository.saveSerializedKeymap(KeymapProfileCodec.serialize(profile))
    }
}
