package com.android.liteime.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.android.liteime.stt.DeepgramApiKeyParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

class SettingsRepository(
    private val context: Context,
) {
    companion object {
        private val API_KEY = stringPreferencesKey("deepgram_api_key")
        private val ACTIVE_KEYMAP = stringPreferencesKey("active_keymap")
        private val ADVANCED_UNLOCKED = booleanPreferencesKey("advanced_unlocked")
        private val VOLUME_KEYS_DETECTED = booleanPreferencesKey("volume_keys_detected")
    }

    private val safePreferencesFlow: Flow<androidx.datastore.preferences.core.Preferences> =
        context.liteImeDataStore.data.catch { failure ->
            if (failure is IOException) {
                emit(emptyPreferences())
            } else {
                throw failure
            }
        }

    suspend fun getDeepgramApiKey(): String = safePreferencesFlow
        .map { it[API_KEY].orEmpty() }
        .first()

    suspend fun saveDeepgramApiKey(apiKey: String) {
        val normalizedApiKey = DeepgramApiKeyParser.extractFromText(apiKey)
            ?: DeepgramApiKeyParser.normalize(apiKey)
        context.liteImeDataStore.edit { preferences ->
            if (normalizedApiKey.isBlank()) {
                preferences -= API_KEY
            } else {
                preferences[API_KEY] = normalizedApiKey
            }
        }
    }

    suspend fun getSerializedKeymap(): String? = safePreferencesFlow
        .map { it[ACTIVE_KEYMAP] }
        .first()

    fun serializedKeymapFlow(): Flow<String?> = safePreferencesFlow
        .map { it[ACTIVE_KEYMAP] }
        .distinctUntilChanged()

    suspend fun saveSerializedKeymap(serialized: String) {
        context.liteImeDataStore.edit { it[ACTIVE_KEYMAP] = serialized }
    }

    suspend fun isAdvancedUnlocked(): Boolean = safePreferencesFlow
        .map { it[ADVANCED_UNLOCKED] ?: false }
        .first()

    suspend fun setAdvancedUnlocked(unlocked: Boolean) {
        context.liteImeDataStore.edit { it[ADVANCED_UNLOCKED] = unlocked }
    }

    suspend fun areVolumeKeysDetected(): Boolean = safePreferencesFlow
        .map { it[VOLUME_KEYS_DETECTED] ?: false }
        .first()

    suspend fun setVolumeKeysDetected(detected: Boolean) {
        context.liteImeDataStore.edit { it[VOLUME_KEYS_DETECTED] = detected }
    }
}
