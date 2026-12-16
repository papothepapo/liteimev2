package com.android.liteime.typing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WeightedLexiconRepositoryTest {
    @Test
    fun commonFrequencyRankWinsTheReportedSequences() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(
                LexiconEntry("good", "4663", 8),
                LexiconEntry("home", "4663", 7),
                LexiconEntry("york", "9675", 2),
                LexiconEntry("work", "9675", 9),
                LexiconEntry("gelsemium", "435736486", 10),
                LexiconEntry("help", "4357", 8),
                LexiconEntry("dimers", "34637", 10),
                LexiconEntry("find", "3463", 8),
                LexiconEntry("tinea", "84632", 10),
                LexiconEntry("time", "8463", 8),
                LexiconEntry("louden", "568336", 10),
                LexiconEntry("love", "5683", 8),
                LexiconEntry("daws", "3297", 10),
                LexiconEntry("day", "329", 8),
                LexiconEntry("hello", "43556", 8),
                LexiconEntry("cant", "2268", 7),
            ),
            seedTerms = setOf("good", "home", "work", "help", "find", "time", "love", "day", "can't"),
        )

        assertEquals("good", repository.suggestionsForSequence("4663").first().text.lowercase())
        assertEquals("work", repository.suggestionsForSequence("9675").first().text.lowercase())
        assertEquals("help", repository.suggestionsForSequence("4357").first().text.lowercase())
        assertEquals("find", repository.suggestionsForSequence("3463").first().text.lowercase())
        assertEquals("time", repository.suggestionsForSequence("8463").first().text.lowercase())
        assertEquals("love", repository.suggestionsForSequence("5683").first().text.lowercase())
        assertEquals("day", repository.suggestionsForSequence("329").first().text.lowercase())
        assertEquals("hello", repository.suggestionsForSequence("43556").first().text.lowercase())
        assertTrue(repository.suggestionsForSequence("2268").first().text.lowercase() in setOf("cant", "can't"))
    }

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
    fun exactLengthBeatsLongerCompletionEvenWhenCompletionHasHigherBaseWeight() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(
                LexiconEntry("hell", "4355", 9_000),
                LexiconEntry("hello", "43556", 10_000),
            ),
            seedTerms = emptySet(),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "4355",
            context = EditorContext(textBeforeCursor = "already "),
            limit = 2,
        )

        assertEquals(listOf("hell", "hello"), suggestions.map { it.text })
    }

    @Test
    fun acceptedNewWordIsAddedToTheSuggestionIndex() {
        val repository = WeightedLexiconRepository(emptyList(), emptySet())

        repository.recordAcceptedWord("Zebra")

        val suggestions = repository.suggestionsForSequence("93272", EditorContext(), limit = 3)
        assertEquals("Zebra", suggestions.first().text)
        assertTrue(suggestions.first().isLearned)
    }

    @Test
    fun rawDigitsAreNotAcceptedAsLearnedWords() {
        val repository = WeightedLexiconRepository(emptyList(), emptySet())

        repository.recordAcceptedWord("2345")

        assertFalse(repository.suggestionsForSequence("2345").any { it.isLearned })
    }

    @Test
    fun obscureExactWordDoesNotBeatCommonLongerCompletion() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(
                LexiconEntry("vine", "8463", 8),
                LexiconEntry("times", "84637", 243),
            ),
            seedTerms = emptySet(),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "8463",
            context = EditorContext(textBeforeCursor = "the "),
            limit = 2,
        )

        assertEquals(listOf("times", "vine"), suggestions.map { it.text })
    }

    @Test
    fun absentSeedTermDoesNotOutrankMoreCommonWord() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(LexiconEntry("well", "9355", 1_562)),
            seedTerms = setOf("we'll"),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "9355",
            context = EditorContext(textBeforeCursor = "all "),
            limit = 2,
        )

        assertEquals("well", suggestions.first().text)
        assertTrue(suggestions.any { it.text.equals("we'll", ignoreCase = true) })
    }

    @Test
    fun newlineStartsNewSentenceAndIsPartOfCacheKey() {
        val repository = WeightedLexiconRepository(
            baseEntries = listOf(LexiconEntry("hello", "43556", 100)),
            seedTerms = emptySet(),
        )

        assertEquals(
            "Hello",
            repository.suggestionsForSequence(
                sequence = "43556",
                context = EditorContext(textBeforeCursor = "First line\n"),
                limit = 1,
            ).single().text,
        )
        assertEquals(
            "hello",
            repository.suggestionsForSequence(
                sequence = "43556",
                context = EditorContext(textBeforeCursor = "First line "),
                limit = 1,
            ).single().text,
        )
    }

    @Test
    fun cachedEmptyQuerySeesNewlyLearnedWord() {
        val repository = WeightedLexiconRepository(emptyList(), emptySet())

        assertTrue(
            repository.suggestionsForSequence(
                sequence = "93272",
                context = EditorContext(textBeforeCursor = "the "),
                limit = 3,
            ).isEmpty(),
        )

        repository.recordAcceptedWord("zebra")

        assertEquals(
            "zebra",
            repository.suggestionsForSequence(
                sequence = "93272",
                context = EditorContext(textBeforeCursor = "the "),
                limit = 3,
            ).single().text,
        )
    }

    @Test
    fun hugeLearnedCountDoesNotOverflowRanking() {
        val repository = WeightedLexiconRepository(
            baseEntries = emptyList(),
            seedTerms = emptySet(),
            learnedWords = mapOf("zebra" to Int.MAX_VALUE),
        )

        val suggestions = repository.suggestionsForSequence(
            sequence = "93272",
            context = EditorContext(textBeforeCursor = "the "),
            limit = 1,
        )

        assertEquals("zebra", suggestions.single().text)
    }
}
