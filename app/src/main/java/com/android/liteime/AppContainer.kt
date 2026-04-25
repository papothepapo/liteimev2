package com.android.liteime

import android.app.Application
import androidx.room.Room
import com.android.liteime.data.AssetLexiconLoader
import com.android.liteime.data.EmojiRecentRepository
import com.android.liteime.data.LiteImeDatabase
import com.android.liteime.data.PreferencesKeymapRepository
import com.android.liteime.data.RoomBackedLexiconRepository
import com.android.liteime.data.SettingsRepository
import com.android.liteime.input.DefaultActionDispatcher
import com.android.liteime.stt.DeepgramSpeechTranscriber

class AppContainer(
    private val application: Application,
) {
    val database: LiteImeDatabase by lazy {
        Room.databaseBuilder(
            application,
            LiteImeDatabase::class.java,
            "liteime.db",
        ).fallbackToDestructiveMigration().build()
    }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(application)
    }

    val keymapRepository by lazy {
        PreferencesKeymapRepository(settingsRepository)
    }

    val actionDispatcher by lazy {
        DefaultActionDispatcher()
    }

    val emojiRecentRepository by lazy {
        EmojiRecentRepository(database.emojiRecentDao())
    }

    val lexiconRepository by lazy {
        val assetBundle = AssetLexiconLoader(application.assets).load()
        RoomBackedLexiconRepository(
            baseEntries = assetBundle.entries,
            customSeedTerms = assetBundle.seedTerms,
            learnedWordDao = database.learnedWordDao(),
        )
    }

    fun createSpeechTranscriber(): DeepgramSpeechTranscriber = DeepgramSpeechTranscriber(application)
}

