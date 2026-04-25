package com.android.liteime.typing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class T9TypingEngineTest {
    private val repository = WeightedLexiconRepository(
        baseEntries = listOf(
            LexiconEntry("hello", "43556", 100),
            LexiconEntry("held", "4353", 70),
            LexiconEntry("good", "4663", 90),
        ),
        seedTerms = setOf("mobiwire"),
    )

    @Test
    fun predictiveModeSuggestsExpectedWord() {
        val engine = T9TypingEngine(repository)

        engine.onDigit(4, 1L)
        engine.onDigit(3, 2L)
        engine.onDigit(5, 3L)
        engine.onDigit(5, 4L)
        val snapshot = engine.onDigit(6, 5L)

        assertEquals("hello", snapshot.composingText.lowercase())
        assertTrue(snapshot.suggestions.any { it.text.equals("hello", ignoreCase = true) })
    }

    @Test
    fun predictiveModeUsesEditorContextForSentenceCase() {
        val engine = T9TypingEngine(repository)

        engine.onDigit(4, 1L, EditorContext(textBeforeCursor = "done. "))
        engine.onDigit(3, 2L, EditorContext(textBeforeCursor = "done. "))
        engine.onDigit(5, 3L, EditorContext(textBeforeCursor = "done. "))
        engine.onDigit(5, 4L, EditorContext(textBeforeCursor = "done. "))
        val snapshot = engine.onDigit(6, 5L, EditorContext(textBeforeCursor = "done. "))

        assertEquals("Hello", snapshot.composingText)
    }

    @Test
    fun multiTapUpperCyclesLetters() {
        val engine = T9TypingEngine(repository)
        engine.cycleMode()

        engine.onDigit(2, 1L)
        val secondTap = engine.onDigit(2, 500L)

        assertEquals("B", secondTap.composingText)
    }

    @Test
    fun numericModeCollectsDigits() {
        val engine = T9TypingEngine(repository)
        engine.cycleMode()
        engine.cycleMode()
        engine.cycleMode()

        engine.onDigit(2, 10L)
        val snapshot = engine.onDigit(3, 20L)

        assertEquals("23", snapshot.composingText)
    }
}
