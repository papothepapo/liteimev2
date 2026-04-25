package com.android.liteime.typing

import kotlin.test.Test
import kotlin.test.assertEquals

class QuickPunctuationCyclerTest {
    @Test
    fun cyclesAndReplacesWithinWindow() {
        val cycler = QuickPunctuationCycler(cycleWindowMs = 500L)

        val first = cycler.next(100L)
        val second = cycler.next(400L)
        val reset = cycler.next(1_200L)

        assertEquals(QuickPunctuationCycler.Emission(".", 0), first)
        assertEquals(QuickPunctuationCycler.Emission(",", 1), second)
        assertEquals(QuickPunctuationCycler.Emission(".", 0), reset)
    }
}

