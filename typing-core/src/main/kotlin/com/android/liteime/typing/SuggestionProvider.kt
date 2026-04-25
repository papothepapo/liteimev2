package com.android.liteime.typing

interface SuggestionProvider {
    fun suggestionsForSequence(sequence: String, context: EditorContext, limit: Int = 12): List<Suggestion>
}

