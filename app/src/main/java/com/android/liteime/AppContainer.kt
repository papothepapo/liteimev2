package com.android.liteime

import android.app.Application
import android.util.Log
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppContainer(
    private val application: Application,
) {
    private companion object {
        const val TAG = "AppContainer"
    }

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

    private val lexiconRepositoryLock = Mutex()

    @Volatile
    private var lexiconRepository: LexiconRepository? = null

    suspend fun loadLexiconRepository(): LexiconRepository {
        lexiconRepository?.let { return it }
        return lexiconRepositoryLock.withLock {
            lexiconRepository?.let { return@withLock it }
            val repository = withContext(Dispatchers.IO) {
                val assetBundle = AssetLexiconLoader(application.assets).load()
                val learnedWords = try {
                    database.learnedWordDao().getAll().associate { it.word to it.acceptCount }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Unable to load learned words", error)
                    emptyMap()
                }
                RoomBackedLexiconRepository(
                    baseEntries = assetBundle.entries,
                    customSeedTerms = assetBundle.seedTerms,
                    learnedWordDao = database.learnedWordDao(),
                    initialLearnedWords = learnedWords,
                )
            }
            lexiconRepository = repository
            repository
        }
    }

    fun createSpeechTranscriber(): DeepgramSpeechTranscriber = DeepgramSpeechTranscriber(application)
}
