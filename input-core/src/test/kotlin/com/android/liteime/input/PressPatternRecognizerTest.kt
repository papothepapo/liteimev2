package com.android.liteime.input

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PressPatternRecognizerTest {
    @Test
    fun emitsPressAfterDoublePressWindowExpires() {
        val recognizer = PressPatternRecognizer(doublePressWindowMs = 200L, usesDoublePress = { true })

        val immediate = recognizer.onKeyUp(KeyCodes.POUND, 100L)
        val ready = recognizer.drainReady(350L)

        assertNull(immediate)
        assertEquals(listOf(HardwareTrigger(KeyCodes.POUND, GestureType.PRESS)), ready)
    }

    @Test
    fun emitsDoublePressInsteadOfTwoSinglePresses() {
        val recognizer = PressPatternRecognizer(doublePressWindowMs = 300L, usesDoublePress = { true })

        recognizer.onKeyUp(KeyCodes.POUND, 100L)
        val second = recognizer.onKeyUp(KeyCodes.POUND, 250L)
        val ready = recognizer.drainReady(700L)

        assertEquals(HardwareTrigger(KeyCodes.POUND, GestureType.DOUBLE_PRESS), second)
        assertEquals(emptyList(), ready)
    }

    @Test
    fun emitsHoldReleaseAfterLongPress() {
        val recognizer = PressPatternRecognizer()

        val longPress = recognizer.onKeyLongPress(KeyCodes.POUND)
        val release = recognizer.onKeyUp(KeyCodes.POUND, 500L)

        assertEquals(HardwareTrigger(KeyCodes.POUND, GestureType.LONG_PRESS), longPress)
        assertEquals(HardwareTrigger(KeyCodes.POUND, GestureType.HOLD_RELEASE), release)
    }

    @Test
    fun ignoresDuplicateLongPressCallbacks() {
        val recognizer = PressPatternRecognizer()

        val first = recognizer.onKeyLongPress(KeyCodes.POUND)
        val second = recognizer.onKeyLongPress(KeyCodes.POUND)
        val release = recognizer.onKeyUp(KeyCodes.POUND, 500L)

        assertEquals(HardwareTrigger(KeyCodes.POUND, GestureType.LONG_PRESS), first)
        assertNull(second)
        assertEquals(HardwareTrigger(KeyCodes.POUND, GestureType.HOLD_RELEASE), release)
    }
}
