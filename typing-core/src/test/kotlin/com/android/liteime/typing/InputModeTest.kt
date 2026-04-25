package com.android.liteime.typing

import kotlin.test.Test
import kotlin.test.assertEquals

class InputModeTest {
    @Test
    fun cyclesThroughExpectedModes() {
        assertEquals(InputMode.MULTITAP_UPPER, InputMode.PREDICTIVE_EN.next())
        assertEquals(InputMode.MULTITAP_LOWER, InputMode.MULTITAP_UPPER.next())
        assertEquals(InputMode.NUMERIC, InputMode.MULTITAP_LOWER.next())
        assertEquals(InputMode.PREDICTIVE_EN, InputMode.NUMERIC.next())
    }
}

