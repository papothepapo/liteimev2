package com.android.liteime.typing

data class CompositionSnapshot(
    val inputMode: InputMode,
    val composingText: String,
    val rawSequence: String,
    val suggestions: List<Suggestion>,
    val selectedIndex: Int,
)

