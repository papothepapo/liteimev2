package com.android.liteime.input

import kotlin.test.Test
import kotlin.test.assertContains

class SupportedKeysTest {
    @Test
    fun includesVolumeAndCallKeysForRemapping() {
        val supported = SupportedKeys.remappableKeys(volumeKeysDetected = false)

        assertContains(supported, KeyCodes.CALL)
        assertContains(supported, KeyCodes.VOLUME_UP)
        assertContains(supported, KeyCodes.VOLUME_DOWN)
    }

    @Test
    fun includesVerticalDpadKeysForRemapping() {
        val supported = SupportedKeys.remappableKeys(volumeKeysDetected = false)

        assertContains(supported, KeyCodes.DPAD_UP)
        assertContains(supported, KeyCodes.DPAD_DOWN)
    }
}
