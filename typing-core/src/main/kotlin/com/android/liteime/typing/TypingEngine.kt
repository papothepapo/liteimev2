package com.android.liteime.typing

interface TypingEngine {
    val inputMode: InputMode

    fun snapshot(context: EditorContext = EditorContext()): CompositionSnapshot

    fun cycleMode(context: EditorContext = EditorContext()): CompositionSnapshot

    fun onDigit(digit: Int, eventTime: Long, context: EditorContext = EditorContext()): CompositionSnapshot

    fun onBackspace(context: EditorContext = EditorContext()): CompositionSnapshot

    fun selectNextSuggestion(context: EditorContext = EditorContext()): CompositionSnapshot

    fun selectPreviousSuggestion(context: EditorContext = EditorContext()): CompositionSnapshot

    fun commitCurrentSelection(context: EditorContext = EditorContext()): String?

    fun hasComposition(): Boolean

    fun clear()
}

