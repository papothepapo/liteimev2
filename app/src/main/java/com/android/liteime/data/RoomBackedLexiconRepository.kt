package com.android.liteime.data

import android.util.Log
import com.android.liteime.typing.LexiconEntry
import com.android.liteime.typing.EditorContext
import com.android.liteime.typing.LexiconRepository
import com.android.liteime.typing.Suggestion
import com.android.liteime.typing.WeightedLexiconRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

class RoomBackedLexiconRepository(
    baseEntries: List<LexiconEntry>,
    customSeedTerms: Set<String>,
    private val learnedWordDao: LearnedWordDao,
) : LexiconRepository {
    private companion object {
        const val TAG = "RoomLexiconRepository"
        val WORD_PATTERN = Regex("[a-z]+(?:'[a-z]+)*")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val delegate = WeightedLexiconRepository(
        baseEntries = baseEntries,
        seedTerms = customSeedTerms,
    )

    init {
        scope.launch {
            try {
                val learnedWords = learnedWordDao.getAll().associate { it.word to it.acceptCount }
                delegate.primeLearnedWords(learnedWords)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to load learned words", error)
            }
        }
    }

    override fun suggestionsForSequence(
        sequence: String,
        context: EditorContext,
        limit: Int,
    ): List<Suggestion> = delegate.suggestionsForSequence(
        sequence = sequence,
        context = context,
        limit = limit,
    )

    override fun recordAcceptedWord(word: String) {
        val normalized = word.trim().lowercase(Locale.US)
        if (!normalized.matches(WORD_PATTERN)) return
        delegate.recordAcceptedWord(normalized)
        scope.launch {
            try {
                val updated = learnedWordDao.incrementExisting(normalized)
                if (updated == 0) {
                    val inserted = learnedWordDao.insertIgnore(
                        LearnedWordEntity(
                            word = normalized,
                            acceptCount = 1,
                        ),
                    )
                    if (inserted == -1L) {
                        learnedWordDao.incrementExisting(normalized)
                    }
                }
            } catch (error: Exception) {
                Log.e(TAG, "Unable to persist learned word", error)
            }
        }
    }

    override fun customSeedTerms(): Set<String> = delegate.customSeedTerms()
}

