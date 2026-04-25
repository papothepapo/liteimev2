package com.android.liteime.typing

data class LexiconEntry(
    val word: String,
    val digitSequence: String,
    val baseWeight: Int,
    val isSeeded: Boolean = false,
    val learnedWeight: Int = 0,
)

