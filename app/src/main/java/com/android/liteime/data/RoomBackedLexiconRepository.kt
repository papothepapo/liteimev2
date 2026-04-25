package com.android.liteime.data

import com.android.liteime.typing.LexiconEntry
import com.android.liteime.typing.EditorContext
import com.android.liteime.typing.LexiconRepository
import com.android.liteime.typing.Suggestion
import com.android.liteime.typing.WeightedLexiconRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RoomBackedLexiconRepository(
    baseEntries: List<LexiconEntry>,
    customSeedTerms: Set<String>,
    private val learnedWordDao: LearnedWordDao,
) : LexiconRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val delegate = WeightedLexiconRepository(
        baseEntries = baseEntries,
        seedTerms = customSeedTerms,
    )

    init {
        scope.launch {
            val learnedWords = runCatching {
                learnedWordDao.getAll().associate { it.word to it.acceptCount }
            }.getOrDefault(emptyMap())
            delegate.primeLearnedWords(learnedWords)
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
        delegate.recordAcceptedWord(word)
        scope.launch {
            val normalized = word.lowercase()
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
        }
    }

    override fun customSeedTerms(): Set<String> = delegate.customSeedTerms()
}
