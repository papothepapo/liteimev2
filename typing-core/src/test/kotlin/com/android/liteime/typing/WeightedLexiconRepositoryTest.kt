package com.android.liteime.typing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeightedLexiconRepositoryTest {
    @Test
    fun seedTermsAreSearchableEvenWhenMissingFromBaseLexicon() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(LexiconEntry("held", "4353", 70)),
            seedTerms = setOf("hello"),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "43556",
            context = EditorContext(),
            limit = 5,
        )

        assertTrue(suggestions.any { it.text.equals("hello", ignoreCase = true) })
        assertEquals("Hello", suggestions.first().text)
    }

    @Test
    fun strongerBaseWeightCanBeatShorterExactMatch() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(
                LexiconEntry("hell", "4355", 90),
                LexiconEntry("hello", "43556", 140),
            ),
            seedTerms = emptySet(),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "4355",
            context = EditorContext(),
            limit = 2,
        )

        assertEquals(listOf("Hello", "Hell"), suggestions.map { it.text })
    }
}
