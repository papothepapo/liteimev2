package com.android.liteime.typing

interface LexiconRepository {
    fun suggestionsForSequence(
        sequence: String,
        context: EditorContext = EditorContext(),
        limit: Int = 12,
    ): List<Suggestion>

    fun recordAcceptedWord(word: String)

    fun customSeedTerms(): Set<String>
}
