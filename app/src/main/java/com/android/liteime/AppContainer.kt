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
import com.android.liteime.typing.LexiconRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart

class AppContainer(
    private val application: Application,
) {
    private val lexiconScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    private val lexiconRepositoryDeferred: Deferred<LexiconRepository> by lazy {
        lexiconScope.async(start = CoroutineStart.LAZY) {
            val assetBundle = AssetLexiconLoader(application.assets).load()
            RoomBackedLexiconRepository(
                baseEntries = assetBundle.entries,
                customSeedTerms = assetBundle.seedTerms,
                learnedWordDao = database.learnedWordDao(),
            )
        }
    }

    fun loadLexiconRepository(): Deferred<LexiconRepository> = lexiconRepositoryDeferred

    fun createSpeechTranscriber(): DeepgramSpeechTranscriber = DeepgramSpeechTranscriber(application)
}


