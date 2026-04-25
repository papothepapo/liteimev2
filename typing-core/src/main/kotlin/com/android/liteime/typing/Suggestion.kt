package com.android.liteime.typing

data class Suggestion(
    val text: String,
    val score: Int,
    val isLearned: Boolean = false,
    val isSeeded: Boolean = false,
)

